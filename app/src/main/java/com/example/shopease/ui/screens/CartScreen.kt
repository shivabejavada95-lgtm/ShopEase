package com.example.shopease.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

// Shopping cart item model
private data class CartItem(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val pricePence: Long = 0L,
    val quantity: Long = 1L,
    val label: String = "",
    val available: Boolean = true
)

// Convert pence into British currency
private fun cartPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

// Main cart screen
// The authenticated user ID is received from MainActivity
@Composable
fun CartScreen(
    userId: String,
    onBackClick: () -> Unit,
    onCheckoutClick: () -> Unit
) {
    if (userId.isBlank()) {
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
                    text = "Please sign in to view your cart.",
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

    key(userId) {
        FirestoreCartScreen(
            userId = userId,
            onBackClick = onBackClick,
            onCheckoutClick = onCheckoutClick
        )
    }
}

// Firebase Firestore cart functionality
@Composable
private fun FirestoreCartScreen(
    userId: String,
    onBackClick: () -> Unit,
    onCheckoutClick: () -> Unit
) {
    val db = remember {
        FirebaseFirestore.getInstance()
    }

    // Separate shopping cart for each user
    val cartRef = remember(userId) {
        db.collection("users")
            .document(userId)
            .collection("cart")
    }

    // Products collection
    val productsRef = remember {
        db.collection("products")
    }

    // Store product information
    var products by remember {
        mutableStateOf<Map<String, CartItem>>(emptyMap())
    }

    // Store cart quantities
    var cartQuantities by remember {
        mutableStateOf<Map<String, Long>>(emptyMap())
    }

    var productsLoading by remember {
        mutableStateOf(true)
    }

    var cartLoading by remember {
        mutableStateOf(true)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    var operationError by remember {
        mutableStateOf<String?>(null)
    }

    var pendingChanges by remember {
        mutableStateOf(false)
    }

    var productsCached by remember {
        mutableStateOf(true)
    }

    var cartCached by remember {
        mutableStateOf(true)
    }

    var retryCount by remember {
        mutableStateOf(0)
    }

    // Retrieve products and cart items in real time
    DisposableEffect(userId, retryCount) {

        productsLoading = true
        cartLoading = true
        errorMessage = null
        productsCached = true
        cartCached = true

        // Listen for product changes
        val productListener = productsRef.addSnapshotListener(
            MetadataChanges.INCLUDE
        ) { snapshot, error ->

            productsLoading = false

            if (error != null || snapshot == null) {
                errorMessage = "Unable to load products."
                return@addSnapshotListener
            }

            productsCached = snapshot.metadata.isFromCache

            products = snapshot.documents.mapNotNull { document ->

                val name = document.get("name") as? String
                    ?: return@mapNotNull null

                val price = document.get("pricePence") as? Long
                    ?: return@mapNotNull null

                if (name.isBlank() || price !in 0L..100_000_000L) {
                    return@mapNotNull null
                }

                document.id to CartItem(
                    id = document.id,
                    name = name,
                    category = document.get("category") as? String ?: "",
                    pricePence = price,
                    label = document.get("label") as? String
                        ?: name.take(2).uppercase(),
                    available = document.get("available") as? Boolean
                        ?: true
                )
            }.toMap()
        }

        // Listen for changes in the current user's cart
        val cartListener = cartRef.addSnapshotListener(
            MetadataChanges.INCLUDE
        ) { snapshot, error ->

            cartLoading = false

            if (error != null || snapshot == null) {
                errorMessage = "Unable to load your cart."
                return@addSnapshotListener
            }

            pendingChanges = snapshot.metadata.hasPendingWrites()
            cartCached = snapshot.metadata.isFromCache

            cartQuantities = snapshot.documents.mapNotNull { document ->

                val quantity = document.get("quantity") as? Long
                    ?: return@mapNotNull null

                if (quantity in 1L..99L) {
                    document.id to quantity
                } else {
                    null
                }
            }.toMap()
        }

        // Remove Firebase listeners when leaving the screen
        onDispose {
            productListener.remove()
            cartListener.remove()
        }
    }

    // Combine product details with shopping cart quantities
    val cartItems = cartQuantities.map { (productId, quantity) ->

        val product = products[productId]

        product?.copy(
            quantity = quantity
        ) ?: CartItem(
            id = productId,
            name = "Unavailable product",
            quantity = quantity,
            available = false,
            label = "?"
        )
    }.sortedBy { it.name }

    // Increase product quantity
    fun increaseQuantity(productId: String) {

        val quantity = cartQuantities[productId] ?: return

        if (quantity >= 99L) {
            operationError = "Maximum quantity reached."
            return
        }

        cartRef.document(productId)
            .update(
                "quantity",
                FieldValue.increment(1L)
            )
            .addOnFailureListener {
                operationError = "Unable to increase quantity."
            }
    }

    // Remove a product from Firestore
    fun removeProduct(productId: String) {

        cartRef.document(productId)
            .delete()
            .addOnFailureListener {
                operationError = "Unable to remove product."
            }
    }

    // Decrease product quantity
    fun decreaseQuantity(productId: String) {

        val quantity = cartQuantities[productId] ?: return

        if (quantity > 1L) {

            cartRef.document(productId)
                .update(
                    "quantity",
                    FieldValue.increment(-1L)
                )
                .addOnFailureListener {
                    operationError = "Unable to decrease quantity."
                }

        } else {
            removeProduct(productId)
        }
    }

    // Display shopping cart UI
    CartContent(
        cartItems = cartItems,
        isLoading = productsLoading || cartLoading,
        errorMessage = errorMessage,
        pendingChanges = pendingChanges,
        isOffline = productsCached || cartCached,
        onBackClick = onBackClick,
        onCheckoutClick = onCheckoutClick,
        onIncrease = { productId ->
            increaseQuantity(productId)
        },
        onDecrease = { productId ->
            decreaseQuantity(productId)
        },
        onRemove = { productId ->
            removeProduct(productId)
        },
        onRetry = {
            retryCount++
        }
    )

    // Display Firestore operation errors
    operationError?.let { message ->

        AlertDialog(
            onDismissRequest = {
                operationError = null
            },
            title = {
                Text(
                    text = "Cart update failed",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(message)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        operationError = null
                    }
                ) {
                    Text("OK")
                }
            }
        )
    }
}

// Shopping cart user interface
@Composable
private fun CartContent(
    cartItems: List<CartItem>,
    isLoading: Boolean,
    errorMessage: String?,
    pendingChanges: Boolean,
    isOffline: Boolean,
    onBackClick: () -> Unit,
    onCheckoutClick: () -> Unit,
    onIncrease: (String) -> Unit,
    onDecrease: (String) -> Unit,
    onRemove: (String) -> Unit,
    onRetry: () -> Unit
) {
    var productToRemove by remember {
        mutableStateOf<CartItem?>(null)
    }

    // Calculate total number of items
    val totalItems = cartItems.sumOf {
        it.quantity
    }

    // Calculate total shopping price
    val subtotal = cartItems.sumOf {
        it.pricePence * it.quantity
    }

    // Check whether all products are available
    val allAvailable = cartItems.all {
        it.available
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

            // Cart header
            CartHeader(
                totalItems = totalItems,
                onBackClick = onBackClick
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
                errorMessage != null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = errorMessage,
                            color = Color(0xFFDC2626),
                            fontSize = 16.sp
                        )

                        Spacer(
                            modifier = Modifier.height(16.dp)
                        )

                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF7C3AED)
                            )
                        ) {
                            Text("Try again")
                        }
                    }
                }

                // Empty shopping cart
                cartItems.isEmpty() -> {
                    EmptyCartContent(
                        onShopClick = onBackClick,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Display cart products
                else -> {

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {

                        item {
                            Text(
                                text = "Your items",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF172554)
                            )
                        }

                        items(
                            items = cartItems,
                            key = { it.id }
                        ) { item ->

                            CartProductCard(
                                item = item,
                                onIncrease = {
                                    onIncrease(item.id)
                                },
                                onDecrease = {
                                    if (item.quantity == 1L) {
                                        productToRemove = item
                                    } else {
                                        onDecrease(item.id)
                                    }
                                },
                                onRemove = {
                                    productToRemove = item
                                }
                            )
                        }

                        // Shopping order summary
                        item {
                            if (allAvailable) {

                                OrderSummaryCard(
                                    subtotal = subtotal,
                                    totalItems = totalItems
                                )

                            } else {

                                Text(
                                    text = "Remove unavailable products " +
                                            "before checkout.",
                                    color = Color(0xFFDC2626),
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        // Firebase synchronisation status
                        if (pendingChanges) {

                            item {
                                Text(
                                    text = "Saving cart changes...",
                                    color = Color(0xFF7C3AED)
                                )
                            }

                        } else if (isOffline) {

                            item {
                                Text(
                                    text = "Waiting for updated cart data. " +
                                            "Check your internet connection.",
                                    color = Color(0xFF92400E)
                                )
                            }
                        }
                    }

                    // Checkout section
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
                                    text = "Total",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF172554)
                                )

                                Text(
                                    text = if (allAvailable) {
                                        cartPrice(subtotal)
                                    } else {
                                        "Unavailable"
                                    },
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF7C3AED)
                                )
                            }

                            Spacer(
                                modifier = Modifier.height(16.dp)
                            )

                            Button(
                                onClick = onCheckoutClick,
                                enabled = allAvailable &&
                                        !pendingChanges &&
                                        !isOffline &&
                                        cartItems.isNotEmpty(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF7C3AED),
                                    contentColor = Color.White
                                )
                            ) {
                                Text(
                                    text = "Proceed to Checkout",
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

    // Confirmation dialog before removing a product
    productToRemove?.let { product ->

        AlertDialog(
            onDismissRequest = {
                productToRemove = null
            },
            title = {
                Text(
                    text = "Remove product?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Do you want to remove ${product.name} " +
                            "from your cart?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRemove(product.id)
                        productToRemove = null
                    }
                ) {
                    Text(
                        text = "Remove",
                        color = Color(0xFFDC2626)
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        productToRemove = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

// Shopping cart header
@Composable
private fun CartHeader(
    totalItems: Long,
    onBackClick: () -> Unit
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
                vertical = 20.dp
            )
    ) {

        TextButton(
            onClick = onBackClick,
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(
                text = "← Continue shopping",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(
            modifier = Modifier.height(12.dp)
        )

        Text(
            text = "My Cart",
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )

        Spacer(
            modifier = Modifier.height(8.dp)
        )

        Text(
            text = if (totalItems == 1L) {
                "1 item in your shopping cart"
            } else {
                "$totalItems items in your shopping cart"
            },
            fontSize = 15.sp,
            color = Color.White.copy(alpha = 0.9f)
        )
    }
}

// Individual shopping cart product card
@Composable
private fun CartProductCard(
    item: CartItem,
    onIncrease: () -> Unit,
    onDecrease: () -> Unit,
    onRemove: () -> Unit
) {
    val backgroundColor = when (item.category) {
        "Electronics" -> Color(0xFFEDE9FE)
        "Fashion" -> Color(0xFFFCE7F3)
        "Home" -> Color(0xFFDBEAFE)
        "Beauty" -> Color(0xFFFFE4E6)
        "Sports" -> Color(0xFFDCFCE7)
        else -> Color(0xFFE0E7FF)
    }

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
                .padding(16.dp)
        ) {

            // Product details
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {

                Box(
                    modifier = Modifier
                        .size(70.dp)
                        .background(
                            color = backgroundColor,
                            shape = RoundedCornerShape(18.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.label.take(3),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF4C1D95)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = item.category,
                        fontSize = 12.sp,
                        color = Color(0xFF6B7280)
                    )

                    Spacer(
                        modifier = Modifier.height(4.dp)
                    )

                    Text(
                        text = item.name,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172554)
                    )

                    Spacer(
                        modifier = Modifier.height(6.dp)
                    )

                    if (item.available) {

                        Text(
                            text = "${cartPrice(item.pricePence)} each",
                            fontSize = 14.sp,
                            color = Color(0xFF7C3AED),
                            fontWeight = FontWeight.SemiBold
                        )

                    } else {

                        Text(
                            text = "Currently unavailable",
                            fontSize = 14.sp,
                            color = Color(0xFFDC2626),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(
                modifier = Modifier.height(14.dp)
            )

            // Quantity controls
            if (item.available) {

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {

                        // Decrease quantity
                        FilledTonalButton(
                            onClick = onDecrease,
                            modifier = Modifier.size(44.dp),
                            contentPadding = PaddingValues(0.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = Color(0xFFEDE9FE),
                                contentColor = Color(0xFF7C3AED)
                            )
                        ) {
                            Text(
                                text = "−",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // Current quantity
                        Text(
                            text = item.quantity.toString(),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF172554)
                        )

                        // Increase quantity
                        Button(
                            onClick = onIncrease,
                            enabled = item.quantity < 99L,
                            modifier = Modifier.size(44.dp),
                            contentPadding = PaddingValues(0.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF7C3AED),
                                contentColor = Color.White
                            )
                        ) {
                            Text(
                                text = "+",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // Total product price
                    Text(
                        text = cartPrice(
                            item.pricePence * item.quantity
                        ),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF172554)
                    )
                }
            }

            // Remove product button
            TextButton(
                onClick = onRemove,
                contentPadding = PaddingValues(0.dp)
            ) {
                Text(
                    text = "Remove item",
                    color = Color(0xFFDC2626),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

// Order summary card
@Composable
private fun OrderSummaryCard(
    subtotal: Long,
    totalItems: Long
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFFEDE9FE)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {

            Text(
                text = "Order Summary",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4C1D95)
            )

            // Subtotal
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (totalItems == 1L) {
                        "Subtotal (1 item)"
                    } else {
                        "Subtotal ($totalItems items)"
                    },
                    color = Color(0xFF5B5270)
                )

                Text(
                    text = cartPrice(subtotal),
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF172554)
                )
            }

            // Delivery charges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Delivery",
                    color = Color(0xFF5B5270)
                )

                Text(
                    text = "FREE",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF15803D)
                )
            }

            HorizontalDivider(
                color = Color(0xFFD8B4FE)
            )

            // Final amount
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Total amount",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF172554)
                )

                Text(
                    text = cartPrice(subtotal),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color(0xFF7C3AED)
                )
            }
        }
    }
}

// Empty shopping cart screen
@Composable
private fun EmptyCartContent(
    onShopClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {

        Box(
            modifier = Modifier
                .size(110.dp)
                .background(
                    color = Color(0xFFEDE9FE),
                    shape = RoundedCornerShape(32.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "🛒",
                fontSize = 48.sp
            )
        }

        Spacer(
            modifier = Modifier.height(24.dp)
        )

        Text(
            text = "Your cart is empty",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF172554)
        )

        Spacer(
            modifier = Modifier.height(10.dp)
        )

        Text(
            text = "Discover products and add your favourites.",
            fontSize = 14.sp,
            color = Color(0xFF6B7280)
        )

        Spacer(
            modifier = Modifier.height(24.dp)
        )

        Button(
            onClick = onShopClick,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF7C3AED),
                contentColor = Color.White
            )
        ) {
            Text(
                text = "Start Shopping",
                modifier = Modifier.padding(8.dp),
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// Jetpack Compose Preview with products
@Preview(
    name = "Shopping Cart",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun CartScreenPreview() {
    ShopEaseTheme {
        CartContent(
            cartItems = listOf(
                CartItem(
                    id = "1",
                    name = "Wireless Headphones",
                    category = "Electronics",
                    pricePence = 2999L,
                    quantity = 2L,
                    label = "WH"
                ),
                CartItem(
                    id = "2",
                    name = "Everyday Backpack",
                    category = "Fashion",
                    pricePence = 2499L,
                    quantity = 1L,
                    label = "BP"
                ),
                CartItem(
                    id = "3",
                    name = "Ceramic Mug",
                    category = "Home",
                    pricePence = 899L,
                    quantity = 1L,
                    label = "CM"
                )
            ),
            isLoading = false,
            errorMessage = null,
            pendingChanges = false,
            isOffline = false,
            onBackClick = {},
            onCheckoutClick = {},
            onIncrease = {},
            onDecrease = {},
            onRemove = {},
            onRetry = {}
        )
    }
}

// Jetpack Compose Preview for empty cart
@Preview(
    name = "Empty Shopping Cart",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun EmptyCartScreenPreview() {
    ShopEaseTheme {
        CartContent(
            cartItems = emptyList(),
            isLoading = false,
            errorMessage = null,
            pendingChanges = false,
            isOffline = false,
            onBackClick = {},
            onCheckoutClick = {},
            onIncrease = {},
            onDecrease = {},
            onRemove = {},
            onRetry = {}
        )
    }
}