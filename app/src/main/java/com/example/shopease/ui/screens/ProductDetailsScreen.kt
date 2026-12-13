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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.shopease.network.RetrofitInstance
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

// Product details data model
private data class ProductDetails(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val pricePence: Long = 0L,
    val description: String = "",
    val imageUrl: String = "",
    val rating: Double = 0.0,
    val stock: Int = 0
)

// Results of shopping cart operations
private enum class CartUpdateResult {
    SUCCESS,
    OUT_OF_STOCK,
    MAXIMUM_QUANTITY,
    INVALID_QUANTITY
}

// Convert pence into British currency
private fun productDetailsPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

// Format the API category name
private fun formatProductCategory(category: String): String {
    return category
        .replace("-", " ")
        .replaceFirstChar { it.uppercase() }
}

// Main product details screen
@Composable
fun ProductDetailsScreen(
    userId: String,
    productId: String,
    onBackClick: () -> Unit,
    onCartClick: () -> Unit
) {
    // Validate authenticated user
    if (userId.isBlank() || userId.contains("/")) {

        ProductMessageScreen(
            message = "Please sign in to view products.",
            onBackClick = onBackClick
        )

        return
    }

    // Validate Retrofit product ID
    val numericProductId = productId.toIntOrNull()

    if (
        numericProductId == null ||
        numericProductId <= 0 ||
        numericProductId.toString() != productId
    ) {
        ProductMessageScreen(
            message = "Invalid product.",
            onBackClick = onBackClick
        )

        return
    }

    // Reset screen state when the selected product changes
    key(userId, productId) {

        ApiProductDetailsScreen(
            userId = userId,
            productId = numericProductId,
            onBackClick = onBackClick,
            onCartClick = onCartClick
        )
    }
}

// Retrofit product information and Firebase cart functionality
@Composable
private fun ApiProductDetailsScreen(
    userId: String,
    productId: Int,
    onBackClick: () -> Unit,
    onCartClick: () -> Unit
) {
    val context = LocalContext.current

    val db = remember {
        FirebaseFirestore.getInstance()
    }

    // Firebase is used to store shopping cart quantities
    val cartItemRef = remember(userId, productId) {
        db.collection("users")
            .document(userId)
            .collection("cart")
            .document(productId.toString())
    }

    // Product information retrieved from Retrofit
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
        mutableIntStateOf(0)
    }

    // Retrieve selected product using Retrofit API
    LaunchedEffect(productId, retryCount) {

        isLoading = true
        errorMessage = null
        product = null

        try {

            // Load products using the same API as DashboardScreen
            val response = RetrofitInstance.api.getProducts(
                limit = 0
            )

            // Find the selected product
            val selectedProduct = response.products.firstOrNull {
                it.id == productId
            }

            if (selectedProduct == null) {

                errorMessage =
                    "This product is currently unavailable."

            } else if (
                selectedProduct.title.isBlank() ||
                selectedProduct.category.isBlank() ||
                !selectedProduct.price.isFinite() ||
                selectedProduct.price < 0 ||
                selectedProduct.price > 1_000_000
            ) {

                errorMessage =
                    "Product information is incomplete."

            } else {

                // Convert API price into pence
                val pricePence = BigDecimal
                    .valueOf(selectedProduct.price)
                    .movePointRight(2)
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact()

                // Use the product image or thumbnail
                val imageUrl = selectedProduct.images
                    .firstOrNull {
                        it.isNotBlank()
                    }
                    ?: selectedProduct.thumbnail

                // Convert API response into screen information
                product = ProductDetails(
                    id = selectedProduct.id.toString(),

                    name = selectedProduct.title,

                    category = formatProductCategory(
                        selectedProduct.category
                    ),

                    pricePence = pricePence,

                    description = selectedProduct.description,

                    imageUrl = imageUrl,

                    rating = selectedProduct.rating.toDouble(),

                    stock = selectedProduct.stock.coerceAtLeast(0)
                )
            }

        } catch (cancelled: CancellationException) {

            throw cancelled

        } catch (exception: Exception) {

            errorMessage =
                "Unable to load product details. " +
                        "Please check your internet connection."

        } finally {

            isLoading = false
        }
    }

    // Add the selected API product to Firebase shopping cart
    fun addToCart(quantity: Long) {

        val selectedProduct = product ?: return

        if (isAddingToCart) {
            return
        }

        if (quantity !in 1L..99L) {
            cartError = "Invalid product quantity."
            return
        }

        if (selectedProduct.stock <= 0) {
            cartError = "This product is currently out of stock."
            return
        }

        if (quantity > selectedProduct.stock.toLong()) {
            cartError = "Selected quantity exceeds available stock."
            return
        }

        isAddingToCart = true
        cartError = null

        // Use a transaction to safely update cart quantities
        db.runTransaction { transaction ->

            val currentCartItem = transaction.get(cartItemRef)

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

            // Check maximum allowed quantity
            if (updatedQuantity > 99L) {
                return@runTransaction CartUpdateResult.MAXIMUM_QUANTITY
            }

            // Check available API stock
            if (updatedQuantity > selectedProduct.stock.toLong()) {
                return@runTransaction CartUpdateResult.OUT_OF_STOCK
            }

            // Save only quantity to Firestore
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

                CartUpdateResult.OUT_OF_STOCK -> {
                    cartError =
                        "The requested quantity exceeds available stock."
                }

                CartUpdateResult.MAXIMUM_QUANTITY -> {
                    cartError =
                        "You cannot add more than 99 units of this product."
                }

                CartUpdateResult.INVALID_QUANTITY -> {
                    cartError =
                        "Invalid shopping cart quantity."
                }
            }

        }.addOnFailureListener { exception ->

            isAddingToCart = false

            android.util.Log.e(
                "ShopEaseCart",
                "Failed to add product to cart",
                exception
            )

            cartError =
                "Unable to add product to cart. " +
                        "Please check your internet connection."
        }
    }

    // Android native sharing functionality
    fun shareProduct(selectedProduct: ProductDetails) {

        val shareText = """
            Check out this product on ShopEase!

            ${selectedProduct.name}

            Category: ${selectedProduct.category}

            Price: ${productDetailsPrice(selectedProduct.pricePence)}

            Rating: ${String.format(Locale.UK, "%.1f", selectedProduct.rating)} / 5

            ${selectedProduct.description}

            Discover more. Shop with ease.
        """.trimIndent()

        // Create Android sharing intent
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

    // Display product details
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

    // Successfully added to cart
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
                    text = "${product?.name ?: "Product"} has been " +
                            "successfully added to your shopping cart.",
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
    var quantity by rememberSaveable {
        mutableLongStateOf(1L)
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
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CircularProgressIndicator(
                                color = Color(0xFF7C3AED)
                            )

                            Text(
                                text = "Loading product details...",
                                color = Color(0xFF6B7280)
                            )
                        }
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

                // Product information
                else -> {

                    val maximumQuantity = minOf(
                        99L,
                        product.stock.toLong()
                    )

                    val available = product.stock > 0

                    LaunchedEffect(maximumQuantity) {
                        quantity = quantity.coerceIn(
                            1L,
                            maximumQuantity.coerceAtLeast(1L)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {

                        // Display product image using Coil
                        ProductVisualCard(
                            product = product
                        )

                        // Product information card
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

                                // Category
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

                                // Product title
                                Text(
                                    text = product.name,
                                    fontSize = 26.sp,
                                    lineHeight = 32.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF172554)
                                )

                                // Product rating
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "★",
                                        fontSize = 22.sp,
                                        color = Color(0xFFF59E0B)
                                    )

                                    Text(
                                        text = String.format(
                                            Locale.UK,
                                            "%.1f / 5",
                                            product.rating
                                        ),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF475569)
                                    )
                                }

                                // Product price
                                Text(
                                    text = productDetailsPrice(
                                        product.pricePence
                                    ),
                                    fontSize = 30.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF7C3AED)
                                )

                                // Stock availability
                                Surface(
                                    color = if (available) {
                                        Color(0xFFDCFCE7)
                                    } else {
                                        Color(0xFFFEE2E2)
                                    },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text(
                                        text = if (available) {
                                            "${product.stock} in stock"
                                        } else {
                                            "Out of Stock"
                                        },
                                        modifier = Modifier.padding(
                                            horizontal = 12.dp,
                                            vertical = 7.dp
                                        ),
                                        color = if (available) {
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
                            maximumQuantity = maximumQuantity,
                            enabled = available && !isAddingToCart,
                            onIncrease = {
                                if (quantity < maximumQuantity) {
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

                            Button(
                                onClick = {
                                    onAddToCart(quantity)
                                },
                                enabled = available &&
                                        !isAddingToCart &&
                                        quantity <= maximumQuantity,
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
                                        text = if (available) {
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

// Display API product image using Coil
@Composable
private fun ProductVisualCard(
    product: ProductDetails
) {
    var imageFailed by remember(product.imageUrl) {
        mutableStateOf(false)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(260.dp),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.White
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 3.dp
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFF5F3FF),
                            Color.White,
                            Color(0xFFEDE9FE)
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {

            if (product.imageUrl.isNotBlank() && !imageFailed) {

                AsyncImage(
                    model = product.imageUrl,
                    contentDescription = product.name,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    contentScale = ContentScale.Fit,
                    onError = {
                        imageFailed = true
                    }
                )

            } else {

                // Display product initials if image is unavailable
                Box(
                    modifier = Modifier
                        .size(130.dp)
                        .background(
                            color = Color(0xFFEDE9FE),
                            shape = RoundedCornerShape(32.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = product.name.take(2).uppercase(Locale.UK),
                        fontSize = 42.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF4C1D95)
                    )
                }
            }
        }
    }
}

// Product quantity selection
@Composable
private fun ProductQuantityCard(
    quantity: Long,
    pricePence: Long,
    maximumQuantity: Long,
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
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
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

                    Text(
                        text = quantity.toString(),
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172554)
                    )

                    // Increase quantity
                    Button(
                        onClick = onIncrease,
                        enabled = enabled && quantity < maximumQuantity,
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

                Text(
                    text = productDetailsPrice(
                        pricePence * quantity
                    ),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF7C3AED)
                )
            }
        }
    }
}

// Invalid user or product message
@Composable
private fun ProductMessageScreen(
    message: String,
    onBackClick: () -> Unit
) {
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
                text = message,
                fontSize = 16.sp,
                color = Color(0xFFDC2626),
                textAlign = TextAlign.Center
            )

            Button(
                onClick = onBackClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF7C3AED)
                )
            ) {
                Text("Go Back")
            }
        }
    }
}

// Jetpack Compose product details preview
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
                id = "1",
                name = "Essence Mascara Lash Princess",
                category = "Beauty",
                pricePence = 999L,
                description = "A popular mascara that provides " +
                        "volume and definition for everyday use.",
                imageUrl = "",
                rating = 4.5,
                stock = 99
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

// Out-of-stock product preview
@Preview(
    name = "Out of Stock",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun UnavailableProductPreview() {
    ShopEaseTheme {
        ProductDetailsContent(
            product = ProductDetails(
                id = "2",
                name = "Everyday Backpack",
                category = "Fashion",
                pricePence = 2499L,
                description = "A lightweight everyday backpack.",
                imageUrl = "",
                rating = 4.2,
                stock = 0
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

// Loading preview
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

// Error preview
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