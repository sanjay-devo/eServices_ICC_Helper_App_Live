package com.icc.eserviceshelper

import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.icc.eserviceshelper.databinding.ActivityApplyBinding
import com.icc.eserviceshelper.models.Category
import com.icc.eserviceshelper.models.ServiceItem
import com.icc.eserviceshelper.repository.FirebaseRepository
import kotlinx.coroutines.launch

class ApplyActivity : AppCompatActivity() {

    private lateinit var binding: ActivityApplyBinding
    private val repository = FirebaseRepository()
    
    private var allCategories: List<Category> = emptyList()
    private var selectedCategory: Category? = null
    private var selectedServiceItem: ServiceItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityApplyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupToolbar()
        loadDataAndSetupSpinners()
        setupListeners()
    }

    private fun setupToolbar() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }
    }

    private fun loadDataAndSetupSpinners() {
        binding.progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val result = repository.getCategoriesOnce()
                result.onSuccess { (categories, _) ->
                    allCategories = categories.filter { it.isVisible && it.title.isNotBlank() }
                    Log.d("ApplyActivity", "Successfully loaded ${allCategories.size} categories from Firebase")
                    setupServiceSpinner()
                    handleIntents()
                }.onFailure { exception ->
                    Log.e("ApplyActivity", "Failed to load categories from Firebase", exception)
                    Toast.makeText(this@ApplyActivity, "Failed to load services: ${exception.message}", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e("ApplyActivity", "Unexpected error loading services", e)
                Toast.makeText(this@ApplyActivity, "Failed to load services", Toast.LENGTH_SHORT).show()
            } finally {
                binding.progressBar.visibility = View.GONE
            }
        }
    }

    private fun setupServiceSpinner() {
        val serviceTitles = allCategories.map { it.title }
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, serviceTitles)
        binding.actvService.setAdapter(adapter)

        binding.actvService.setOnItemClickListener { _, _, position, _ ->
            val selectedTitle = binding.actvService.text.toString()
            val category = allCategories.find { it.title == selectedTitle } ?: allCategories.getOrNull(position)
            if (category != null) {
                onServiceSelected(category)
            }
        }
    }

    private fun onServiceSelected(category: Category, preselectSubserviceTitle: String? = null) {
        selectedCategory = category
        selectedServiceItem = null
        binding.actvSubservice.setText("", false)
        
        val subservices = category.items?.values?.filter { it.isVisible && it.title.isNotBlank() } ?: emptyList()
        val subserviceTitles = subservices.map { it.title }
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, subserviceTitles)
        binding.actvSubservice.setAdapter(adapter)

        if (preselectSubserviceTitle != null) {
            val item = subservices.find { it.title == preselectSubserviceTitle }
            if (item != null) {
                selectedServiceItem = item
                binding.actvSubservice.setText(item.title, false)
            }
        }

        binding.actvSubservice.setOnItemClickListener { _, _, position, _ ->
            val selectedSubTitle = binding.actvSubservice.text.toString()
            selectedServiceItem = subservices.find { it.title == selectedSubTitle } ?: subservices.getOrNull(position)
        }
    }

    private fun handleIntents() {
        val intentServiceTitle = intent.getStringExtra("SERVICE_TITLE")
        val intentSubserviceTitle = intent.getStringExtra("SUBSERVICE_TITLE")

        if (intentServiceTitle != null) {
            val category = allCategories.find { it.title.equals(intentServiceTitle, ignoreCase = true) }
            if (category != null) {
                binding.actvService.setText(category.title, false)
                onServiceSelected(category, intentSubserviceTitle)
            }
        }
    }

    private fun setupListeners() {
        binding.btnSubmitApply.setOnClickListener {
            validateAndSubmit()
        }
    }

    private fun validateAndSubmit() {
        val name = binding.etName.text.toString().trim()
        val mobile = binding.etMobile.text.toString().trim()
        val service = binding.actvService.text.toString()
        val subservice = binding.actvSubservice.text.toString()

        var isValid = true

        if (service.isEmpty()) {
            binding.tilService.error = getString(R.string.error_invalid_service)
            isValid = false
        } else {
            binding.tilService.error = null
        }

        if (subservice.isEmpty()) {
            binding.tilSubservice.error = getString(R.string.error_invalid_subservice)
            isValid = false
        } else {
            binding.tilSubservice.error = null
        }

        if (name.isEmpty()) {
            binding.tilName.error = getString(R.string.error_invalid_name)
            isValid = false
        } else {
            binding.tilName.error = null
        }

        if (mobile.length != 10) {
            binding.tilMobile.error = getString(R.string.error_invalid_mobile)
            isValid = false
        } else {
            binding.tilMobile.error = null
        }

        if (isValid) {
            submitOrder(service, subservice, name, mobile)
        }
    }

    private fun submitOrder(service: String, subservice: String, name: String, mobile: String) {
        binding.progressBar.visibility = View.VISIBLE
        binding.btnSubmitApply.isEnabled = false

        lifecycleScope.launch {
            val result = repository.applyForService(service, subservice, name, mobile)
            binding.progressBar.visibility = View.GONE
            binding.btnSubmitApply.isEnabled = true

            if (result.isSuccess) {
                Toast.makeText(this@ApplyActivity, R.string.msg_apply_success, Toast.LENGTH_LONG).show()
                finish()
            } else {
                Log.e("ApplyActivity", "Failed to submit order to Firebase", result.exceptionOrNull())
                Toast.makeText(this@ApplyActivity, "Error: ${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
