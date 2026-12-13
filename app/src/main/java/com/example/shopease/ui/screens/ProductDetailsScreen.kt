package com.example.shopease.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.firebase.firestore.FirebaseFirestore
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

// Product details data model
private data class ProductDetails(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val pricePence: Long = 0L,
    val description: String = "",
    val label: String = "",
    val available: Boolean = true
)

// Cart transaction results
private enum class CartUpdateResult {
    SUCCESS,
    UNAVAILABLE,
    MAXIMUM_QUANTITY,
    INVALID_QUANTITY
}

// Convert pence into British currency
private fun productDetailsPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

// Main product details screen
// User ID and product ID are received from MainActivity
@Composable
fun ProductDetailsScreen(
    userId: String,
    productId: String,
    onBackClick: () -> Unit,
    onCartClick: () -> Unit
) {
    // Check whether the user is signed in
    if (userId.isBlank() || userId.contains("/")) {

        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Please sign in to view products.",
                    fontSize = 16.sp
                )

                Button(
                    onClick = onBackClick
                ) {
                    Text("Go Back")
                }
            }
        }

        return
    }

    // Validate the selected product ID
    if (productId.isBlank() || productId.contains("/")) {

        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Invalid product.",
                    fontSize = 16.sp,
                    color = Color(0xFFDC2626)
                )

                Button(
                    onClick = onBackClick
                ) {
                    Text("Go Back")
                }
            }
        }

        return
    }

    // Reset screen state when the user or product changes
    key(userId, productId) {
        FirestoreProductDetails(
            userId = userId,
            productId = productId,
            onBackClick = onBackClick,
            onCartClick = onCartClick
        )
    }
}

// Firebase Firestore product functionality
@Composable
private fun FirestoreProductDetails(
    userId: String,
    productId: String,
    onBackClick: () -> Unit,
    onCartClick: () -> Unit
) {
    val db = remember {
        FirebaseFirestore.getInstance()
    }

    val context = LocalContext.current

    // Reference to the selected product
    val productRef = remember(productId) {
        db.collection("products")
            .document(productId)
    }

    // Reference to the current user's shopping cart
    val cartItemRef = remember(userId, productId) {
        db.collection("users")
            .document(userId)
            .collection("cart")
            .document(productId)
    }

    // Product information
    var product by remember {
        mutableStateOf<ProductDetails?>(null)
    }

    var isLoading by remember {
        mutableStateOf(true)
    }

    var isAddingToCart by remember {
        mutableStateOf(false)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    var cartError by remember {
        mutableStateOf<String?>(null)
    }

    var showSuccessDialog by rememberSaveable {
        mutableStateOf(false)
    }

    var retryCount by remember {
        mutableStateOf(0)
    }

    // Retrieve selected product information from Firestore
    DisposableEffect(productId, retryCount) {

        isLoading = true
        errorMessage = null
        product = null

        val listener = productRef.addSnapshotListener { document, error ->

            isLoading = false

            if (error != null) {
                product = null

                errorMessage =
                    "Unable to load product details."

                return@addSnapshotListener
            }

            if (document == null || !document.exists()) {
                product = null

                errorMessage =
                    "This product is currently unavailable."

                return@addSnapshotListener
            }

            val name = document.get("name") as? String

            val category = document.get("category") as? String

            val price = document.get("pricePence") as? Long

            val description =
                document.get("description") as? String ?: ""

            val label =
                document.get("label") as? String ?: ""

            val available =
                document.get("available") as? Boolean ?: true

            // Validate Firestore product information
            if (
                name.isNullOrBlank() ||
                category.isNullOrBlank() ||
                price == null ||
                price !in 0L..100_000_000L
            ) {
                product = null

                errorMessage =
                    "Product information is incomplete."

                return@addSnapshotListener
            }

            errorMessage = null

            product = ProductDetails(
                id = document.id,
                name = name,
                category = category,
                pricePence = price,
                description = description,
                label = label.ifBlank {
                    name.take(2).uppercase(Locale.UK)
                },
                available = available
            )
        }

        // Remove listener when leaving the screen
        onDispose {
            listener.remove()
        }
    }

    // Add selected quantity to the user's Firestore cart
    fun addToCart(quantity: Long) {

        if (
            isAddingToCart ||
            quantity !in 1L..99L ||
            product == null
        ) {
            return
        }

        if (product?.available != true) {
            cartError = "This product is currently unavailable."
            return
        }

        isAddingToCart = true
        cartError = null

        // Use a transaction to update the shopping cart
        db.runTransaction { transaction ->

            val currentCartItem = transaction.get(cartItemRef)

            val currentProduct = transaction.get(productRef)

            // Check whether the product still exists
            if (
                !currentProduct.exists() ||
                currentProduct.get("available") == false
            ) {
                return@runTransaction CartUpdateResult.UNAVAILABLE
            }

            // Retrieve the existing quantity
            val existingQuantity = if (currentCartItem.exists()) {

                currentCartItem.get("quantity") as? Long
                    ?: return@runTransaction CartUpdateResult.INVALID_QUANTITY

            } else {
                0L
            }

            if (existingQuantity !in 0L..99L) {
                return@runTransaction CartUpdateResult.INVALID_QUANTITY
            }

            val updatedQuantity = existingQuantity + quantity

            // Maximum quantity is 99 per product
            if (updatedQuantity > 99L) {
                return@runTransaction CartUpdateResult.MAXIMUM_QUANTITY
            }

            // Save the updated quantity
            transaction.set(
                cartItemRef,
                mapOf(
                    "quantity" to updatedQuantity
                )
            )

            CartUpdateResult.SUCCESS

        }.addOnSuccessListener { result ->

            isAddingToCart = false

            when (result) {

                CartUpdateResult.SUCCESS -> {
                    showSuccessDialog = true
                }

                CartUpdateResult.UNAVAILABLE -> {
                    cartError =
                        "This product is currently unavailable."
                }

                CartUpdateResult.MAXIMUM_QUANTITY -> {
                    cartError =
                        "You cannot add more than 99 units of this product."
                }

                CartUpdateResult.INVALID_QUANTITY -> {
                    cartError =
                        "The saved cart quantity is invalid. " +
                                "Please check your shopping cart."
                }
            }

        }.addOnFailureListener {

            isAddingToCart = false

            cartError =
                "Unable to add product to cart. " +
                        "Please check your internet connection."
        }
    }

    // Android native mobile sharing functionality
    fun shareProduct(selectedProduct: ProductDetails) {

        val shareText = """
            Check out this product on ShopEase!

            ${selectedProduct.name}

            Category: ${selectedProduct.category}
            Price: ${productDetailsPrice(selectedProduct.pricePence)}

            ${selectedProduct.description}

            Discover more. Shop with ease.
        """.trimIndent()

        // Create Android share intent
        val shareIntent = Intent(Intent.ACTION_SEND).apply {

            type = "text/plain"

            putExtra(
                Intent.EXTRA_SUBJECT,
                selectedProduct.name
            )

            putExtra(
                Intent.EXTRA_TEXT,
                shareText
            )
        }

        try {

            context.startActivity(
                Intent.createChooser(
                    shareIntent,
                    "Share product using"
                )
            )

        } catch (exception: ActivityNotFoundException) {

            Toast.makeText(
                context,
                "No sharing application available.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // Display product details user interface
    ProductDetailsContent(
        product = product,
        isLoading = isLoading,
        isAddingToCart = isAddingToCart,
        errorMessage = errorMessage,
        onBackClick = onBackClick,
        onCartClick = onCartClick,
        onAddToCart = { quantity ->
            addToCart(quantity)
        },
        onShareClick = { selectedProduct ->
            shareProduct(selectedProduct)
        },
        onRetry = {
            retryCount++
        }
    )

    // Successfully added to cart dialog
    if (showSuccessDialog) {

        AlertDialog(
            onDismissRequest = {
                showSuccessDialog = false
            },
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Added to cart!",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF15803D)
                )
            },
            text = {
                Text(
                    text = "Your product has been successfully " +
                            "added to your shopping cart.",
                    color = Color(0xFF374151)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSuccessDialog = false
                        onCartClick()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF7C3AED),
                        contentColor = Color.White
                    )
                ) {
                    Text("View Cart")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showSuccessDialog = false
                    }
                ) {
                    Text(
                        text = "Continue",
                        color = Color(0xFF7C3AED)
                    )
                }
            }
        )
    }

    // Display shopping cart errors
    cartError?.let { message ->

        AlertDialog(
            onDismissRequest = {
                cartError = null
            },
            containerColor = Color.White,
            title = {
                Text(
                    text = "Unable to add product",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFDC2626)
                )
            },
            text = {
                Text(message)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        cartError = null
                    }
                ) {
                    Text(
                        text = "OK",
                        color = Color(0xFF7C3AED)
                    )
                }
            }
        )
    }
}

// Product details user interface
@Composable
private fun ProductDetailsContent(
    product: ProductDetails?,
    isLoading: Boolean,
    isAddingToCart: Boolean,
    errorMessage: String?,
    onBackClick: () -> Unit,
    onCartClick: () -> Unit,
    onAddToCart: (Long) -> Unit,
    onShareClick: (ProductDetails) -> Unit,
    onRetry: () -> Unit
) {
    // Selected product quantity
    var quantity by rememberSaveable {
        mutableStateOf(1L)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF172554))
            .safeDrawingPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8F7FC))
        ) {

            // Product details header
            ProductDetailsHeader(
                onBackClick = onBackClick,
                onCartClick = onCartClick
            )

            when {

                // Loading state
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Color(0xFF7C3AED)
                        )
                    }
                }

                // Error state
                errorMessage != null || product == null -> {

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = errorMessage
                                ?: "Product details are unavailable.",
                            fontSize = 16.sp,
                            color = Color(0xFFDC2626),
                            textAlign = TextAlign.Center
                        )

                        Spacer(
                            modifier = Modifier.height(18.dp)
                        )

                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF7C3AED)
                            )
                        ) {
                            Text("Try again")
                        }

                        Spacer(
                            modifier = Modifier.height(8.dp)
                        )

                        TextButton(
                            onClick = onBackClick
                        ) {
                            Text(
                                text = "Back to Shopping",
                                color = Color(0xFF7C3AED)
                            )
                        }
                    }
                }

                // Display selected product
                else -> {

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {

                        // Product visual
                        ProductVisualCard(
                            product = product
                        )

                        // Product information
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = Color.White
                            ),
                            elevation = CardDefaults.cardElevation(
                                defaultElevation = 3.dp
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {

                                // Product category
                                Surface(
                                    color = Color(0xFFEDE9FE),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = product.category,
                                        modifier = Modifier.padding(
                                            horizontal = 14.dp,
                                            vertical = 8.dp
                                        ),
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        color = Color(0xFF7C3AED)
                                    )
                                }

                                // Product name
                                Text(
                                    text = product.name,
                                    fontSize = 26.sp,
                                    lineHeight = 32.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF172554)
                                )

                                // Product price
                                Text(
                                    text = productDetailsPrice(
                                        product.pricePence
                                    ),
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF7C3AED)
                                )

                                // Product availability
                                Surface(
                                    color = if (product.available) {
                                        Color(0xFFDCFCE7)
                                    } else {
                                        Color(0xFFFEE2E2)
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = if (product.available) {
                                            "In Stock"
                                        } else {
                                            "Out of Stock"
                                        },
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp,
                                            vertical = 7.dp
                                        ),
                                        color = if (product.available) {
                                            Color(0xFF15803D)
                                        } else {
                                            Color(0xFFDC2626)
                                        },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                HorizontalDivider(
                                    color = Color(0xFFE5E7EB)
                                )

                                // Product description
                                Text(
                                    text = "Product Description",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF172554)
                                )

                                Text(
                                    text = product.description.ifBlank {
                                        "No description available."
                                    },
                                    fontSize = 15.sp,
                                    lineHeight = 23.sp,
                                    color = Color(0xFF6B7280)
                                )
                            }
                        }

                        // Quantity selection
                        ProductQuantityCard(
                            quantity = quantity,
                            pricePence = product.pricePence,
                            enabled = !isAddingToCart && product.available,
                            onIncrease = {
                                if (quantity < 99L) {
                                    quantity++
                                }
                            },
                            onDecrease = {
                                if (quantity > 1L) {
                                    quantity--
                                }
                            }
                        )

                        // Delivery information
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = Color(0xFFDCFCE7)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Text(
                                    text = "🚚",
                                    fontSize = 28.sp
                                )

                                Column {
                                    Text(
                                        text = "Free Delivery",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF166534)
                                    )

                                    Spacer(
                                        modifier = Modifier.height(4.dp)
                                    )

                                    Text(
                                        text = "Cash on Delivery available",
                                        fontSize = 13.sp,
                                        color = Color(0xFF15803D)
                                    )
                                }
                            }
                        }

                        // Android native share button
                        OutlinedButton(
                            onClick = {
                                onShareClick(product)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = Color(0xFF7C3AED)
                            )
                        ) {
                            Text(
                                text = "Share Product",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(
                            modifier = Modifier.height(8.dp)
                        )
                    }

                    // Fixed bottom add-to-cart section
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color.White,
                        shadowElevation = 10.dp,
                        shape = RoundedCornerShape(
                            topStart = 24.dp,
                            topEnd = 24.dp
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp)
                        ) {

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Total Price",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color(0xFF172554)
                                )

                                Text(
                                    text = productDetailsPrice(
                                        product.pricePence * quantity
                                    ),
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF7C3AED)
                                )
                            }

                            Spacer(
                                modifier = Modifier.height(16.dp)
                            )

                            // Add product to shopping cart
                            Button(
                                onClick = {
                                    onAddToCart(quantity)
                                },
                                enabled = !isAddingToCart && product.available,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF7C3AED),
                                    contentColor = Color.White,
                                    disabledContainerColor = Color(0xFFA78BFA)
                                )
                            ) {
                                if (isAddingToCart) {

                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        color = Color.White,
                                        strokeWidth = 2.dp
                                    )

                                    Spacer(
                                        modifier = Modifier.width(12.dp)
                                    )

                                    Text(
                                        text = "Adding to Cart...",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )

                                } else {

                                    Text(
                                        text = if (product.available) {
                                            "Add to Cart"
                                        } else {
                                            "Out of Stock"
                                        },
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// Product details header
@Composable
private fun ProductDetailsHeader(
    onBackClick: () -> Unit,
    onCartClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF172554),
                        Color(0xFF4338CA),
                        Color(0xFF9333EA),
                        Color(0xFFDB2777)
                    )
                ),
                shape = RoundedCornerShape(
                    bottomStart = 28.dp,
                    bottomEnd = 28.dp
                )
            )
            .padding(
                horizontal = 20.dp,
                vertical = 18.dp
            )
    ) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {

            // Back navigation
            TextButton(
                onClick = onBackClick,
                contentPadding = PaddingValues(0.dp)
            ) {
                Text(
                    text = "← Back",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White
                )
            }

            // Navigate to shopping cart
            Button(
                onClick = onCartClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White.copy(alpha = 0.20f),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(
                    text = "View Cart",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(
            modifier = Modifier.height(10.dp)
        )

        Text(
            text = "Product Details",
            fontSize = 29.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )

        Spacer(
            modifier = Modifier.height(6.dp)
        )

        Text(
            text = "Discover more about your favourite products.",
            fontSize = 14.sp,
            color = Color.White.copy(alpha = 0.9f)
        )
    }
}

// Product visual card
@Composable
private fun ProductVisualCard(
    product: ProductDetails
) {
    // Display different colours based on product category
    val backgroundColors = when (product.category) {

        "Electronics" -> listOf(
            Color(0xFFEDE9FE),
            Color(0xFFC4B5FD)
        )

        "Fashion" -> listOf(
            Color(0xFFFCE7F3),
            Color(0xFFF9A8D4)
        )

        "Home" -> listOf(
            Color(0xFFDBEAFE),
            Color(0xFF93C5FD)
        )

        "Beauty" -> listOf(
            Color(0xFFFFE4E6),
            Color(0xFFFDA4AF)
        )

        "Sports" -> listOf(
            Color(0xFFDCFCE7),
            Color(0xFF86EFAC)
        )

        else -> listOf(
            Color(0xFFE0E7FF),
            Color(0xFFA5B4FC)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .background(
                brush = Brush.linearGradient(backgroundColors),
                shape = RoundedCornerShape(26.dp)
            ),
        contentAlignment = Alignment.Center
    ) {

        Box(
            modifier = Modifier
                .size(130.dp)
                .background(
                    color = Color.White.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(32.dp)
                ),
            contentAlignment = Alignment.Center
        ) {

            Text(
                text = product.label.take(3).uppercase(Locale.UK),
                fontSize = 42.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFF4C1D95),
                textAlign = TextAlign.Center
            )
        }
    }
}

// Product quantity selection card
@Composable
private fun ProductQuantityCard(
    quantity: Long,
    pricePence: Long,
    enabled: Boolean,
    onIncrease: () -> Unit,
    onDecrease: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.White
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 3.dp
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            Text(
                text = "Select Quantity",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF172554)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {

                    // Decrease quantity
                    FilledTonalButton(
                        onClick = onDecrease,
                        enabled = enabled && quantity > 1L,
                        modifier = Modifier.size(48.dp),
                        contentPadding = PaddingValues(0.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFFEDE9FE),
                            contentColor = Color(0xFF7C3AED)
                        )
                    ) {
                        Text(
                            text = "−",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    // Display current quantity
                    Text(
                        text = quantity.toString(),
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172554)
                    )

                    // Increase quantity
                    Button(
                        onClick = onIncrease,
                        enabled = enabled && quantity < 99L,
                        modifier = Modifier.size(48.dp),
                        contentPadding = PaddingValues(0.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF7C3AED),
                            contentColor = Color.White
                        )
                    ) {
                        Text(
                            text = "+",
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // Calculate selected quantity price
                Text(
                    text = productDetailsPrice(
                        pricePence * quantity
                    ),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF7C3AED)
                )
            }
        }
    }
}

// Jetpack Compose Preview for product details
@Preview(
    name = "Product Details",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun ProductDetailsScreenPreview() {
    ShopEaseTheme {
        ProductDetailsContent(
            product = ProductDetails(
                id = "headphones",
                name = "Wireless Headphones",
                category = "Electronics",
                pricePence = 2999L,
                description = "Enjoy your favourite music with " +
                        "comfortable wireless headphones designed " +
                        "for everyday listening.",
                label = "WH",
                available = true
            ),
            isLoading = false,
            isAddingToCart = false,
            errorMessage = null,
            onBackClick = {},
            onCartClick = {},
            onAddToCart = {},
            onShareClick = {},
            onRetry = {}
        )
    }
}

// Jetpack Compose Preview for unavailable products
@Preview(
    name = "Out of Stock Product",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun UnavailableProductPreview() {
    ShopEaseTheme {
        ProductDetailsContent(
            product = ProductDetails(
                id = "backpack",
                name = "Everyday Backpack",
                category = "Fashion",
                pricePence = 2499L,
                description = "A lightweight and stylish backpack " +
                        "suitable for university, work and travel.",
                label = "BP",
                available = false
            ),
            isLoading = false,
            isAddingToCart = false,
            errorMessage = null,
            onBackClick = {},
            onCartClick = {},
            onAddToCart = {},
            onShareClick = {},
            onRetry = {}
        )
    }
}

// Jetpack Compose Preview for loading state
@Preview(
    name = "Product Loading",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun ProductLoadingPreview() {
    ShopEaseTheme {
        ProductDetailsContent(
            product = null,
            isLoading = true,
            isAddingToCart = false,
            errorMessage = null,
            onBackClick = {},
            onCartClick = {},
            onAddToCart = {},
            onShareClick = {},
            onRetry = {}
        )
    }
}

// Jetpack Compose Preview for error state
@Preview(
    name = "Product Error",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun ProductErrorPreview() {
    ShopEaseTheme {
        ProductDetailsContent(
            product = null,
            isLoading = false,
            isAddingToCart = false,
            errorMessage = "Unable to load product details.",
            onBackClick = {},
            onCartClick = {},
            onAddToCart = {},
            onShareClick = {},
            onRetry = {}
        )
    }
}