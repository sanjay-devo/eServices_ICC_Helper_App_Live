package com.icc.eserviceshelper.network

import com.google.gson.Gson
import com.icc.eserviceshelper.models.Category
import com.icc.eserviceshelper.models.ServiceItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Service to handle India Cyber Cafe REST API calls.
 */
class ApiService {
    private val gson = Gson()

    /**
     * Fetches service categories and subservices from the REST API.
     * Maps the API's name/subservices structure to the app's Category/ServiceItem models.
     */
    suspend fun fetchServices(): Result<List<Category>> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL("https://icc.indiacybercafe.com/api/services.php")
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json")
            connection.connectTimeout = 10000
            connection.readTimeout = 10000

            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_OK) {
                val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                val apiResponse = gson.fromJson(responseText, ApiServicesResponse::class.java)
                
                if (apiResponse.success) {
                    val categories = apiResponse.services
                        .filter { it.visibility != false }
                        .map { apiCat ->
                            val items = apiCat.subservices
                                .filter { it.visibility != false }
                                .associate { apiSub ->
                                    apiSub.id to ServiceItem(
                                        id = apiSub.id,
                                        title = apiSub.name,
                                        pdf_url = apiSub.pdf_url,
                                        visibility = apiSub.visibility ?: true
                                    )
                                }
                            Category(
                                id = apiCat.id,
                                title = apiCat.name,
                                visibility = apiCat.visibility ?: true,
                                items = items
                            )
                        }
                    Result.success(categories)
                } else {
                    Result.failure(Exception("API returned success=false"))
                }
            } else {
                Result.failure(Exception("Server Error: $responseCode"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Submits a service request to the REST API.
     * The server handles saving to Firebase and sending emails.
     */
    suspend fun submitOrder(
        userName: String,
        mobileNumber: String,
        service: String,
        subservice: String
    ): Result<String> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL("https://icc.indiacybercafe.com/api/service-request.php")
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.connectTimeout = 15000
            connection.readTimeout = 15000

            val payload = mapOf(
                "full_name" to userName,
                "mobile" to mobileNumber,
                "service" to service,
                "subservice" to subservice,
                "source" to "eservices_icc_helper"
            )
            val jsonPayload = gson.toJson(payload)

            OutputStreamWriter(connection.outputStream).use { writer ->
                writer.write(jsonPayload)
            }

            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader()?.use { it.readText() } ?: ""
            
            val response = try {
                gson.fromJson(responseText, ApiSubmitResponse::class.java)
            } catch (e: Exception) {
                null
            }

            if (response != null) {
                if (response.success && responseCode in 200..299) {
                    Result.success(response.message ?: "Success")
                } else {
                    Result.failure(Exception(response.message ?: "Server Error: $responseCode"))
                }
            } else {
                if (responseCode in 200..299) {
                    Result.success("Success")
                } else {
                    Result.failure(Exception("HTTP $responseCode: $responseText"))
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    private data class ApiServicesResponse(val success: Boolean, val services: List<ApiCategory>)
    private data class ApiCategory(val id: String, val name: String, val visibility: Boolean? = true, val subservices: List<ApiSubservice>)
    private data class ApiSubservice(val id: String, val name: String, val pdf_url: String, val visibility: Boolean? = true)
    private data class ApiSubmitResponse(val success: Boolean, val message: String?)
}
