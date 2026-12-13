package com.example.shopease.network

import com.example.shopease.model.Product
import com.example.shopease.model.ProductResponse
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

// API endpoints for ShopEase
interface ProductApi {

    // Fetch all products
    @GET("products")
    suspend fun getProducts(
        @Query("limit") limit: Int = 0
    ): ProductResponse

    // Fetch a single product using its ID
    @GET("products/{id}")
    suspend fun getProductById(
        @Path("id") id: Int
    ): Product

    // Search products by name
    @GET("products/search")
    suspend fun searchProducts(
        @Query("q") query: String
    ): ProductResponse

    // Fetch products by category
    @GET("products/category/{category}")
    suspend fun getProductsByCategory(
        @Path("category") category: String
    ): ProductResponse
}