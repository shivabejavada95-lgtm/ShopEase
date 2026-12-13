package com.example.shopease.model

import com.google.gson.annotations.SerializedName

// Handles the product list response from DummyJSON API
data class ProductResponse(

    @SerializedName("products")
    val products: List<Product> = emptyList(),

    @SerializedName("total")
    val total: Int = 0,

    @SerializedName("skip")
    val skip: Int = 0,

    @SerializedName("limit")
    val limit: Int = 0
)