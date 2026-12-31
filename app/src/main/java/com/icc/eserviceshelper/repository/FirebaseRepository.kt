package com.icc.eserviceshelper.repository

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.database.*
import com.icc.eserviceshelper.models.Category
import com.icc.eserviceshelper.models.Order
import com.icc.eserviceshelper.models.ServiceItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class FirebaseRepository {
    private val database = FirebaseDatabase.getInstance("https://eservices-icc-helper-app-default-rtdb.firebaseio.com/").reference
    private val categoriesRef = database.child("categories")
    private val ordersRef = database.child("orders")
    private val configRef = database.child("config")

    suspend fun getCategoriesOnce(): Result<Pair<List<Category>, Long>> = withContext(Dispatchers.IO) {
        try {
            val snapshot = categoriesRef.get().await() as DataSnapshot
            val version = try {
                val versionSnapshot = configRef.child("categories_version").get().await() as DataSnapshot
                versionSnapshot.getValue(Long::class.java) ?: 0L
            } catch (e: Exception) {
                Log.w("FirebaseRepository", "Could not fetch categories_version: ${e.message}")
                0L
            }
            
            val categories = parseCategoriesSnapshot(snapshot)
            Log.d("FirebaseRepository", "Successfully fetched ${categories.size} categories from Firebase /categories")
            Result.success(Pair(categories, version))
        } catch (e: Exception) {
            Log.e("FirebaseRepository", "Error fetching categories from Firebase /categories", e)
            Result.failure(e)
        }
    }

    suspend fun getRemoteVersion(): Long = withContext(Dispatchers.IO) {
        try {
            val snapshot = configRef.child("categories_version").get().await() as DataSnapshot
            snapshot.getValue(Long::class.java) ?: 0L
        } catch (e: Exception) {
            Log.w("FirebaseRepository", "Error reading categories_version: ${e.message}")
            -1L
        }
    }

    private fun parseVisibility(snapshot: DataSnapshot): Boolean {
        val child = snapshot.child("visibility")
        if (!child.exists() || child.value == null) return true
        return when (val value = child.value) {
            is Boolean -> value
            is String -> value.lowercase() != "false" && value != "0"
            is Number -> value.toInt() != 0
            else -> true
        }
    }

    private fun parseCategoriesSnapshot(snapshot: DataSnapshot): List<Category> {
        val categoriesList = mutableListOf<Category>()
        if (!snapshot.exists()) {
            Log.w("FirebaseRepository", "Categories snapshot does not exist at /categories")
            return categoriesList
        }

        for (categorySnapshot in snapshot.children) {
            if (!categorySnapshot.exists()) continue

            val categoryId = categorySnapshot.key ?: ""
            val title = categorySnapshot.child("title").getValue(String::class.java)?.trim() ?: ""

            if (title.isBlank()) {
                Log.w("FirebaseRepository", "Skipping category $categoryId due to blank title")
                continue
            }

            val categoryVisibility = parseVisibility(categorySnapshot)
            if (!categoryVisibility) {
                Log.d("FirebaseRepository", "Skipping category $categoryId ($title) because visibility is false")
                continue
            }

            val iconUrl = categorySnapshot.child("icon_url").getValue(String::class.java) ?: ""

            val itemsMap = LinkedHashMap<String, ServiceItem>()
            val itemsSnapshot = categorySnapshot.child("items")

            if (itemsSnapshot.exists()) {
                itemsSnapshot.children.forEach { itemSnapshot ->
                    if (itemSnapshot.exists()) {
                        val itemId = itemSnapshot.key ?: ""
                        val itemTitle = itemSnapshot.child("title").getValue(String::class.java)?.trim() ?: ""

                        if (itemTitle.isNotBlank()) {
                            val itemVisibility = parseVisibility(itemSnapshot)
                            if (!itemVisibility) {
                                Log.d("FirebaseRepository", "Skipping subservice $itemId ($itemTitle) in category $title because visibility is false")
                                return@forEach
                            }

                            val pdfUrl = itemSnapshot.child("pdf_url").getValue(String::class.java) ?: ""
                            
                            val keywordsList = mutableListOf<String>()
                            itemSnapshot.child("keywords").children.forEach { kw ->
                                kw.getValue(String::class.java)?.let { keywordsList.add(it) }
                            }

                            val item = ServiceItem(
                                id = itemId,
                                title = itemTitle,
                                pdf_url = pdfUrl,
                                visibility = itemVisibility,
                                keywords = if (keywordsList.isNotEmpty()) keywordsList else null
                            )
                            itemsMap[itemId] = item
                        } else {
                            Log.w("FirebaseRepository", "Skipping subservice item $itemId in category $title due to blank title")
                        }
                    }
                }
            }

            categoriesList.add(
                Category(
                    id = categoryId,
                    title = title,
                    icon_url = iconUrl,
                    visibility = categoryVisibility,
                    items = itemsMap
                )
            )
        }
        return categoriesList
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                val result = task.result
                if (result != null) {
                    continuation.resume(result)
                } else {
                    continuation.resumeWithException(Exception("Result is null"))
                }
            } else {
                continuation.resumeWithException(task.exception ?: Exception("Unknown error"))
            }
        }
    }

    fun getCategories(): Flow<Result<List<Category>>> = callbackFlow {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                launch(Dispatchers.Default) {
                    try {
                        val categoriesList = parseCategoriesSnapshot(snapshot)
                        trySend(Result.success(categoriesList))
                    } catch (e: Exception) {
                        Log.e("FirebaseRepository", "Error in getCategories listener", e)
                        trySend(Result.failure(e))
                    }
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e("FirebaseRepository", "getCategories listener cancelled: ${error.message}", error.toException())
                trySend(Result.failure(error.toException()))
            }
        }
        categoriesRef.addValueEventListener(listener)
        awaitClose { categoriesRef.removeEventListener(listener) }
    }.flowOn(Dispatchers.IO)

    fun getOrders(): Flow<Result<List<Order>>> = callbackFlow {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                launch(Dispatchers.Default) {
                    try {
                        val ordersList = mutableListOf<Order>()
                        for (orderSnapshot in snapshot.children) {
                            val order = orderSnapshot.getValue(Order::class.java)
                            if (order != null) {
                                ordersList.add(order)
                            }
                        }
                        ordersList.sortByDescending { it.timestamp }
                        trySend(Result.success(ordersList))
                    } catch (e: Exception) {
                        Log.e("FirebaseRepository", "Error in getOrders listener", e)
                        trySend(Result.failure(e))
                    }
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.e("FirebaseRepository", "getOrders listener cancelled: ${error.message}", error.toException())
                trySend(Result.failure(error.toException()))
            }
        }
        ordersRef.addValueEventListener(listener)
        awaitClose { ordersRef.removeEventListener(listener) }
    }.flowOn(Dispatchers.IO)

    suspend fun updateOrderStatus(orderId: String, newStatus: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            suspendCancellableCoroutine { continuation ->
                ordersRef.child(orderId).child("status").setValue(newStatus)
                    .addOnSuccessListener {
                        continuation.resume(Result.success(Unit))
                    }
                    .addOnFailureListener {
                        Log.e("FirebaseRepository", "Failed to update order status", it)
                        continuation.resume(Result.failure(it))
                    }
            }
        } catch (e: Exception) {
            Log.e("FirebaseRepository", "Error updating order status", e)
            Result.failure(e)
        }
    }

    suspend fun applyForService(
        serviceTitle: String,
        subserviceTitle: String,
        userName: String,
        mobileNumber: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val orderId = ordersRef.push().key ?: return@withContext Result.failure(Exception("Failed to generate order ID"))
            val order = mapOf(
                "id" to orderId,
                "service" to serviceTitle,
                "subservice" to subserviceTitle,
                "userName" to userName,
                "mobileNumber" to mobileNumber,
                "timestamp" to ServerValue.TIMESTAMP,
                "status" to Order.STATUS_PENDING
            )
            
            suspendCancellableCoroutine { continuation ->
                ordersRef.child(orderId).setValue(order)
                    .addOnSuccessListener {
                        continuation.resume(Result.success(Unit))
                    }
                    .addOnFailureListener {
                        Log.e("FirebaseRepository", "Failed to apply for service", it)
                        continuation.resume(Result.failure(it))
                    }
            }
        } catch (e: Exception) {
            Log.e("FirebaseRepository", "Error applying for service", e)
            Result.failure(e)
        }
    }
}
