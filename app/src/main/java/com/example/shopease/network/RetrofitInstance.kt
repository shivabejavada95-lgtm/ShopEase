package com.example.shopease.network

import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

// Retrofit configuration for ShopEase
object RetrofitInstance {

    // Base URL for DummyJSON API
    private const val BASE_URL = "https://dummyjson.com/"

    // Create Retrofit instance
    private val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    // Create Product API service
    val api: ProductApi by lazy {
        retrofit.create(ProductApi::class.java)
    }
}