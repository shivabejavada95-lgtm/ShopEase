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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.shopease.network.RetrofitInstance
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

// Shopping cart product model
private data class CartItem(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val pricePence: Long = 0L,
    val quantity: Long = 1L,
    val imageUrl: String = "",
    val stock: Int = 0,
    val available: Boolean = true
)

// Convert pence into British currency
private fun cartPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

// Format category names retrieved from API
private fun cartCategory(category: String): String {
    return category
        .replace("-", " ")
        .replaceFirstChar { it.uppercase() }
}

// Main shopping cart screen
@Composable
fun CartScreen(
    userId: String,
    onBackClick: () -> Unit,
    onCheckoutClick: () -> Unit
) {
    // Validate authenticated user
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

// Retrofit product information and Firestore cart functionality
@Composable
private fun FirestoreCartScreen(
    userId: String,
    onBackClick: () -> Unit,
    onCheckoutClick: () -> Unit
) {
    val db = remember {
        FirebaseFirestore.getInstance()
    }

    // Current user's Firebase shopping cart
    val cartRef = remember(userId) {
        db.collection("users")
            .document(userId)
            .collection("cart")
    }

    // Products retrieved from Retrofit API
    var products by remember {
        mutableStateOf<Map<String, CartItem>>(emptyMap())
    }

    // Product quantities retrieved from Firestore
    var cartQuantities by remember {
        mutableStateOf<Map<String, Long>>(emptyMap())
    }

    var productsLoading by remember {
        mutableStateOf(true)
    }

    var cartLoading by remember {
        mutableStateOf(true)
    }

    var productError by remember {
        mutableStateOf<String?>(null)
    }

    var cartError by remember {
        mutableStateOf<String?>(null)
    }

    var operationError by remember {
        mutableStateOf<String?>(null)
    }

    var pendingChanges by remember {
        mutableStateOf(false)
    }

    var cartCached by remember {
        mutableStateOf(true)
    }

    var retryCount by remember {
        mutableIntStateOf(0)
    }

    var updatingProductId by remember {
        mutableStateOf<String?>(null)
    }

    // Retrieve products using Retrofit
    LaunchedEffect(retryCount) {

        productsLoading = true
        productError = null

        try {

            val response = RetrofitInstance.api.getProducts(
                limit = 0
            )

            products = response.products
                .filter { product ->

                    product.id > 0 &&
                            product.title.isNotBlank() &&
                            product.category.isNotBlank() &&
                            product.price.isFinite() &&
                            product.price >= 0 &&
                            product.price <= 1_000_000
                }
                .distinctBy {
                    it.id
                }
                .associate { product ->

                    // Convert API price into pence
                    val pricePence = BigDecimal
                        .valueOf(product.price)
                        .movePointRight(2)
                        .setScale(0, RoundingMode.HALF_UP)
                        .longValueExact()

                    // Retrieve product image
                    val imageUrl = product.thumbnail.ifBlank {
                        product.images.firstOrNull().orEmpty()
                    }

                    product.id.toString() to CartItem(
                        id = product.id.toString(),
                        name = product.title,
                        category = cartCategory(product.category),
                        pricePence = pricePence,
                        imageUrl = imageUrl,
                        stock = product.stock.coerceAtLeast(0),
                        available = product.stock > 0
                    )
                }

            if (products.isEmpty()) {
                productError = "No products could be loaded."
            }

        } catch (cancelled: CancellationException) {

            throw cancelled

        } catch (exception: Exception) {

            android.util.Log.e(
                "ShopEaseCart",
                "Unable to retrieve API products",
                exception
            )

            productError =
                "Unable to load product information. " +
                        "Please check your internet connection."

        } finally {

            productsLoading = false
        }
    }

    // Retrieve shopping cart quantities from Firestore
    DisposableEffect(userId, retryCount) {

        cartLoading = true
        cartError = null
        cartCached = true

        val cartListener = cartRef.addSnapshotListener(
            MetadataChanges.INCLUDE
        ) { snapshot, error ->

            cartLoading = false

            if (error != null || snapshot == null) {

                android.util.Log.e(
                    "ShopEaseCart",
                    "Unable to retrieve shopping cart",
                    error
                )

                cartError = "Unable to load your shopping cart."

                return@addSnapshotListener
            }

            cartError = null

            pendingChanges = snapshot.metadata.hasPendingWrites()

            cartCached = snapshot.metadata.isFromCache

            cartQuantities = snapshot.documents
                .mapNotNull { document ->

                    val quantity = document.get("quantity") as? Long
                        ?: return@mapNotNull null

                    if (quantity in 1L..99L) {

                        document.id to quantity

                    } else {

                        null
                    }
                }
                .toMap()
        }

        // Remove Firebase listener when leaving the screen
        onDispose {
            cartListener.remove()
        }
    }

    // Combine Retrofit product information with Firebase quantities
    val cartItems = remember(products, cartQuantities) {

        cartQuantities.map { (productId, quantity) ->

            val product = products[productId]

            if (product != null) {

                product.copy(
                    quantity = quantity
                )

            } else {

                CartItem(
                    id = productId,
                    name = "Unavailable product",
                    category = "Unavailable",
                    quantity = quantity,
                    stock = 0,
                    available = false
                )
            }

        }.sortedBy {
            it.name
        }
    }

    // Update shopping cart quantity using a Firestore transaction
    fun updateQuantity(
        productId: String,
        change: Long
    ) {
        if (updatingProductId != null) {
            return
        }

        val product = products[productId] ?: return

        val itemRef = cartRef.document(productId)

        updatingProductId = productId
        operationError = null

        db.runTransaction { transaction ->

            val document = transaction.get(itemRef)

            val currentQuantity = document.get("quantity") as? Long
                ?: return@runTransaction false

            val newQuantity = currentQuantity + change

            if (newQuantity !in 1L..99L) {
                return@runTransaction false
            }

            // Prevent increasing beyond available stock
            if (
                change > 0L &&
                newQuantity > product.stock.toLong()
            ) {
                return@runTransaction false
            }

            transaction.update(
                itemRef,
                "quantity",
                newQuantity
            )

            true

        }.addOnSuccessListener { success ->

            updatingProductId = null

            if (!success) {

                operationError =
                    "Unable to update quantity. " +
                            "Please check the available stock."
            }

        }.addOnFailureListener { exception ->

            updatingProductId = null

            android.util.Log.e(
                "ShopEaseCart",
                "Unable to update quantity",
                exception
            )

            operationError =
                "Unable to update product quantity."
        }
    }

    // Increase product quantity
    fun increaseQuantity(productId: String) {

        val quantity = cartQuantities[productId] ?: return

        val product = products[productId] ?: return

        if (quantity >= 99L) {
            operationError = "Maximum quantity reached."
            return
        }

        if (quantity >= product.stock.toLong()) {
            operationError = "Maximum available stock reached."
            return
        }

        updateQuantity(
            productId = productId,
            change = 1L
        )
    }

    // Remove a product from the Firestore cart
    fun removeProduct(productId: String) {

        if (updatingProductId != null) {
            return
        }

        updatingProductId = productId

        cartRef.document(productId)
            .delete()
            .addOnSuccessListener {

                updatingProductId = null

            }
            .addOnFailureListener { exception ->

                updatingProductId = null

                android.util.Log.e(
                    "ShopEaseCart",
                    "Unable to remove product",
                    exception
                )

                operationError = "Unable to remove product."
            }
    }

    // Decrease product quantity
    fun decreaseQuantity(productId: String) {

        val quantity = cartQuantities[productId] ?: return

        if (quantity > 1L) {

            updateQuantity(
                productId = productId,
                change = -1L
            )

        } else {

            removeProduct(productId)
        }
    }

    // Display shopping cart interface
    CartContent(
        cartItems = cartItems,
        isLoading = productsLoading || cartLoading,
        errorMessage = cartError ?: productError,
        pendingChanges = pendingChanges,
        isOffline = cartCached,
        updatingProductId = updatingProductId,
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

    // Display shopping cart operation errors
    operationError?.let { message ->

        AlertDialog(
            onDismissRequest = {
                operationError = null
            },
            containerColor = Color.White,
            title = {
                Text(
                    text = "Cart update failed",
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
                        operationError = null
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

// Shopping cart user interface
@Composable
private fun CartContent(
    cartItems: List<CartItem>,
    isLoading: Boolean,
    errorMessage: String?,
    pendingChanges: Boolean,
    isOffline: Boolean,
    updatingProductId: String?,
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

    // Calculate total shopping cart quantity
    val totalItems = cartItems.sumOf {
        it.quantity
    }

    // Calculate shopping cart subtotal
    val subtotal = cartItems.sumOf {
        it.pricePence * it.quantity
    }

    // Check product availability and stock
    val allAvailable = cartItems.all {
        it.available &&
                it.quantity <= it.stock.toLong()
    }

    val isUpdating = updatingProductId != null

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

            // Shopping cart header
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
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CircularProgressIndicator(
                                color = Color(0xFF7C3AED)
                            )

                            Text(
                                text = "Loading your shopping cart...",
                                color = Color(0xFF6B7280)
                            )
                        }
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

                        // Display individual cart products
                        items(
                            items = cartItems,
                            key = { it.id }
                        ) { item ->

                            CartProductCard(
                                item = item,
                                enabled = !isUpdating && !pendingChanges,
                                isUpdating = updatingProductId == item.id,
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

                        // Order summary
                        item {
                            if (allAvailable) {

                                OrderSummaryCard(
                                    subtotal = subtotal,
                                    totalItems = totalItems
                                )

                            } else {

                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFFEE2E2)
                                ) {
                                    Text(
                                        text = "Please remove unavailable " +
                                                "products or reduce quantities " +
                                                "before checkout.",
                                        modifier = Modifier.padding(16.dp),
                                        color = Color(0xFFDC2626),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }

                        // Firebase synchronisation information
                        if (pendingChanges || isUpdating) {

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

                    // Fixed bottom checkout section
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

                            // Proceed to checkout
                            Button(
                                onClick = onCheckoutClick,
                                enabled = allAvailable &&
                                        !pendingChanges &&
                                        !isOffline &&
                                        !isUpdating &&
                                        cartItems.isNotEmpty(),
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

    // Confirm before removing a product
    productToRemove?.let { product ->

        AlertDialog(
            onDismissRequest = {
                productToRemove = null
            },
            containerColor = Color.White,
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

// Individual shopping cart product
@Composable
private fun CartProductCard(
    item: CartItem,
    enabled: Boolean,
    isUpdating: Boolean,
    onIncrease: () -> Unit,
    onDecrease: () -> Unit,
    onRemove: () -> Unit
) {
    var imageFailed by remember(item.imageUrl) {
        mutableStateOf(false)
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {

                // Product image from Retrofit API
                Box(
                    modifier = Modifier
                        .size(85.dp)
                        .background(
                            color = Color(0xFFF5F3FF),
                            shape = RoundedCornerShape(18.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {

                    if (item.imageUrl.isNotBlank() && !imageFailed) {

                        AsyncImage(
                            model = item.imageUrl,
                            contentDescription = item.name,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp),
                            contentScale = ContentScale.Fit,
                            onError = {
                                imageFailed = true
                            }
                        )

                    } else {

                        Text(
                            text = item.name.take(2).uppercase(Locale.UK),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4C1D95)
                        )
                    }
                }

                // Product information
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

                        Spacer(
                            modifier = Modifier.height(4.dp)
                        )

                        Text(
                            text = "${item.stock} in stock",
                            fontSize = 12.sp,
                            color = Color(0xFF15803D)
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

            // Stock warning
            if (item.available && item.quantity > item.stock.toLong()) {

                Text(
                    text = "Only ${item.stock} units are available. " +
                            "Please reduce the quantity.",
                    fontSize = 13.sp,
                    color = Color(0xFFDC2626)
                )

                Spacer(
                    modifier = Modifier.height(12.dp)
                )
            }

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
                            enabled = enabled,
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

                        // Display current quantity
                        if (isUpdating) {

                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = Color(0xFF7C3AED),
                                strokeWidth = 2.dp
                            )

                        } else {

                            Text(
                                text = item.quantity.toString(),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF172554)
                            )
                        }

                        // Increase quantity
                        Button(
                            onClick = onIncrease,
                            enabled = enabled &&
                                    item.quantity < 99L &&
                                    item.quantity < item.stock.toLong(),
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

                    // Product subtotal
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

            // Remove product
            TextButton(
                onClick = onRemove,
                enabled = enabled,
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

// Shopping cart order summary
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

            // Shopping subtotal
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

// Jetpack Compose shopping cart preview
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
                    name = "Essence Mascara Lash Princess",
                    category = "Beauty",
                    pricePence = 999L,
                    quantity = 2L,
                    stock = 99,
                    available = true
                ),
                CartItem(
                    id = "2",
                    name = "Eyeshadow Palette with Mirror",
                    category = "Beauty",
                    pricePence = 1999L,
                    quantity = 1L,
                    stock = 45,
                    available = true
                ),
                CartItem(
                    id = "3",
                    name = "Powder Canister",
                    category = "Beauty",
                    pricePence = 1499L,
                    quantity = 1L,
                    stock = 30,
                    available = true
                )
            ),
            isLoading = false,
            errorMessage = null,
            pendingChanges = false,
            isOffline = false,
            updatingProductId = null,
            onBackClick = {},
            onCheckoutClick = {},
            onIncrease = {},
            onDecrease = {},
            onRemove = {},
            onRetry = {}
        )
    }
}

// Empty shopping cart preview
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
            updatingProductId = null,
            onBackClick = {},
            onCheckoutClick = {},
            onIncrease = {},
            onDecrease = {},
            onRemove = {},
            onRetry = {}
        )
    }
}

// Loading shopping cart preview
@Preview(
    name = "Shopping Cart Loading",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun CartLoadingPreview() {
    ShopEaseTheme {
        CartContent(
            cartItems = emptyList(),
            isLoading = true,
            errorMessage = null,
            pendingChanges = false,
            isOffline = false,
            updatingProductId = null,
            onBackClick = {},
            onCheckoutClick = {},
            onIncrease = {},
            onDecrease = {},
            onRemove = {},
            onRetry = {}
        )
    }
}