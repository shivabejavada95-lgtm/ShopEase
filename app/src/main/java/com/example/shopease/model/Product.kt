package com.example.shopease.model

import com.google.gson.annotations.SerializedName

// Product model for DummyJSON API
data class Product(

    @SerializedName("id")
    val id: Int = 0,

    @SerializedName("title")
    val title: String = "",

    @SerializedName("description")
    val description: String = "",

    @SerializedName("category")
    val category: String = "",

    @SerializedName("price")
    val price: Double = 0.0,

    @SerializedName("discountPercentage")
    val discountPercentage: Double = 0.0,

    @SerializedName("rating")
    val rating: Double = 0.0,

    @SerializedName("stock")
    val stock: Int = 0,

    @SerializedName("brand")
    val brand: String? = null,

    @SerializedName("thumbnail")
    val thumbnail: String = "",

    @SerializedName("images")
    val images: List<String> = emptyList(),

    @SerializedName("availabilityStatus")
    val availabilityStatus: String = ""
)