package com.example.shopease.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.SetOptions
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

// Product data model
private data class ShopProduct(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val pricePence: Long = 0,
    val description: String = "",
    val label: String = "",
)

// Convert pence into British currency
private fun formatPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

@Composable
fun DashboardScreen() {

    val auth = remember {
        FirebaseAuth.getInstance()
    }

    var userId by remember {
        mutableStateOf(auth.currentUser?.uid)
    }

    // Monitor the authenticated user
    DisposableEffect(auth) {

        val listener = FirebaseAuth.AuthStateListener {
            userId = it.currentUser?.uid
        }

        auth.addAuthStateListener(listener)

        onDispose {
            auth.removeAuthStateListener(listener)
        }
    }

    val currentUserId = userId

    if (currentUserId != null) {
        key(currentUserId) {
            FirestoreDashboard(currentUserId)
        }
    } else {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text("Please sign in to continue.")
        }
    }
}

@Composable
private fun FirestoreDashboard(userId: String) {

    val db = remember {
        FirebaseFirestore.getInstance()
    }

    // Firestore products collection
    val productsRef = remember {
        db.collection("products")
    }

    // Separate shopping cart for each user
    val cartRef = remember(userId) {
        db.collection("users")
            .document(userId)
            .collection("cart")
    }

    var products by remember {
        mutableStateOf<List<ShopProduct>>(emptyList())
    }

    var cart by remember {
        mutableStateOf<Map<String, Long>>(emptyMap())
    }

    var isLoading by remember {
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

    var actionError by remember {
        mutableStateOf<String?>(null)
    }

    var retryCount by remember {
        mutableIntStateOf(0)
    }

    var pendingChanges by remember {
        mutableStateOf(false)
    }

    // Fetch products from Firestore in real time
    DisposableEffect(retryCount, userId) {

        isLoading = true
        cartLoading = true
        productError = null
        cartError = null

        val productListener =
            productsRef.addSnapshotListener { snapshot, error ->

                isLoading = false

                if (error != null) {
                    productError = "Unable to load products."
                    return@addSnapshotListener
                }

                products = snapshot?.documents
                    ?.mapNotNull { document ->

                        val name = (document["name"] as? String)
                            ?: return@mapNotNull null

                        val category = (document["category"] as? String)
                            ?: return@mapNotNull null

                        val price = (document["pricePence"] as? Long)
                            ?: return@mapNotNull null

                        if (
                            name.isBlank() ||
                            category.isBlank() ||
                            price !in 0L..100_000_000L
                        ) {
                            return@mapNotNull null
                        }

                        ShopProduct(
                            id = document.id,
                            name = name,
                            category = category,
                            pricePence = price,
                            description = document.get("description")
                                    as? String ?: "",
                            label = document.get("label")
                                    as? String ?: name.take(2)
                        )
                    }
                    ?.sortedBy { it.name }
                    ?: emptyList()
            }

        // Retrieve the user's saved shopping cart
        val cartListener =
            cartRef.addSnapshotListener(
                MetadataChanges.INCLUDE
            ) { snapshot, error ->

                cartLoading = false

                if (error != null) {
                    cartError = "Unable to load your cart."
                    return@addSnapshotListener
                }

                pendingChanges =
                    snapshot?.metadata?.hasPendingWrites() == true

                cart = snapshot?.documents
                    ?.mapNotNull { document ->

                        val quantity = document.get("quantity")
                                as? Long ?: return@mapNotNull null

                        if (quantity in 1L..99L) {
                            document.id to quantity
                        } else {
                            null
                        }
                    }
                    ?.toMap()
                    ?: emptyMap()
            }

        // Remove listeners when leaving the screen
        onDispose {
            productListener.remove()
            cartListener.remove()
        }
    }

    // Add a product or increase its quantity
    fun addToCart(productId: String) {

        if ((cart[productId] ?: 0L) >= 99L) {
            actionError = "Maximum quantity reached."
            return
        }

        val cartItem = mapOf(
            "quantity" to FieldValue.increment(1L)
        )

        cartRef.document(productId)
            .set(cartItem, SetOptions.merge())
            .addOnFailureListener {
                actionError = "Unable to add product to cart."
            }
    }

    // Remove product completely
    fun removeFromCart(productId: String) {

        cartRef.document(productId)
            .delete()
            .addOnFailureListener {
                actionError = "Unable to remove product."
            }
    }

    // Reduce product quantity
    fun decreaseQuantity(productId: String) {

        val currentQuantity = cart[productId] ?: return

        if (currentQuantity > 1L) {

            cartRef.document(productId)
                .update(
                    "quantity",
                    FieldValue.increment(-1L)
                )
                .addOnFailureListener {
                    actionError = "Unable to update quantity."
                }

        } else {
            removeFromCart(productId)
        }
    }

    DashboardContent(
        products = products,
        cart = cart,
        isLoading = isLoading,
        cartLoading = cartLoading,
        productError = productError,
        cartError = cartError,
        pendingChanges = pendingChanges,
        onAddToCart = { productId ->
            addToCart(productId)
        },
        onDecreaseQuantity = { productId ->
            decreaseQuantity(productId)
        },
        onRemoveProduct = { productId ->
            removeFromCart(productId)
        },
        onRetry = {
            retryCount++
        }
    )

    // Display database operation errors
    actionError?.let { message ->

        AlertDialog(
            onDismissRequest = {
                actionError = null
            },
            title = {
                Text("Something went wrong")
            },
            text = {
                Text(message)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        actionError = null
                    }
                ) {
                    Text("OK")
                }
            }
        )
    }
}

@Composable
private fun DashboardContent(
    products: List<ShopProduct>,
    cart: Map<String, Long>,
    isLoading: Boolean,
    cartLoading: Boolean,
    productError: String?,
    cartError: String?,
    pendingChanges: Boolean,
    onAddToCart: (String) -> Unit,
    onDecreaseQuantity: (String) -> Unit,
    onRemoveProduct: (String) -> Unit,
    onRetry: () -> Unit
) {

    var selectedCategory by rememberSaveable {
        mutableStateOf("All")
    }

    var searchQuery by rememberSaveable {
        mutableStateOf("")
    }

    var selectedProductId by rememberSaveable {
        mutableStateOf<String?>(null)
    }

    var showCart by rememberSaveable {
        mutableStateOf(false)
    }

    // Generate categories from Firestore products
    val categories = listOf("All") +
            products.map { it.category }
                .distinct()
                .sorted()
                .filter { it != "All" }

    val activeCategory = if (selectedCategory in categories) {
        selectedCategory
    } else {
        "All"
    }

    // Search and category filtering
    val visibleProducts = products.filter { product ->

        val matchesCategory =
            activeCategory == "All" ||
                    product.category == activeCategory

        val matchesSearch = product.name.contains(
            searchQuery.trim(),
            ignoreCase = true
        )

        matchesCategory && matchesSearch
    }

    val cartCount = cart.values.sum()

    val selectedProduct = products.find {
        it.id == selectedProductId
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF172554))
            .safeDrawingPadding()
    ) {

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8F7FC)),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {

            // Dashboard header
            item {
                DashboardHeader(
                    cartCount = cartCount,
                    onCartClick = {
                        showCart = true
                    }
                )
            }

            // Product search
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    placeholder = {
                        Text(
                            text = "Search products...",
                            color = Color(0xFF6B7280)
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = Color.White,
                        focusedTextColor = Color(0xFF172554),
                        unfocusedTextColor = Color(0xFF172554),
                        focusedBorderColor = Color(0xFF7C3AED),
                        unfocusedBorderColor = Color(0xFFE5E7EB),
                        cursorColor = Color(0xFF7C3AED)
                    )
                )
            }

            // Product categories
            item {

                Column(
                    modifier = Modifier.padding(horizontal = 20.dp)
                ) {

                    Text(
                        text = "Shop by category",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172554)
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    LazyRow(
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {

                        items(categories) { category ->

                            FilterChip(
                                selected = activeCategory == category,
                                onClick = {
                                    selectedCategory = category
                                },
                                label = {
                                    Text(category)
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color.White,
                                    labelColor = Color(0xFF172554),
                                    selectedContainerColor =
                                        Color(0xFF7C3AED),
                                    selectedLabelColor = Color.White
                                ),
                                shape = RoundedCornerShape(16.dp)
                            )
                        }
                    }
                }
            }

            // Promotional banner
            item {

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFFEDE9FE)
                    )
                ) {

                    Column(
                        modifier = Modifier.padding(20.dp)
                    ) {

                        Text(
                            text = "Find your everyday favourites",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4C1D95)
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = "Explore tech, fashion and home essentials.",
                            fontSize = 14.sp,
                            color = Color(0xFF5B5270)
                        )
                    }
                }
            }

            // Product count
            item {

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    Text(
                        text = if (activeCategory == "All") {
                            "Featured products"
                        } else {
                            activeCategory
                        },
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172554)
                    )

                    Text(
                        text = "${visibleProducts.size} items",
                        fontSize = 13.sp,
                        color = Color(0xFF6B7280)
                    )
                }
            }

            // Loading and error handling
            when {

                isLoading -> {

                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(30.dp),
                            contentAlignment = Alignment.Center
                        ) {

                            CircularProgressIndicator(
                                color = Color(0xFF7C3AED)
                            )
                        }
                    }
                }

                productError != null -> {

                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment =
                                Alignment.CenterHorizontally
                        ) {

                            Text(
                                text = productError,
                                color = Color.Red
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Button(
                                onClick = onRetry
                            ) {
                                Text("Retry")
                            }
                        }
                    }
                }

                products.isEmpty() -> {

                    item {
                        Text(
                            text = "No products available yet.",
                            modifier = Modifier.padding(24.dp),
                            color = Color(0xFF6B7280)
                        )
                    }
                }

                visibleProducts.isEmpty() -> {

                    item {
                        Text(
                            text = "No matching products found.",
                            modifier = Modifier.padding(24.dp),
                            color = Color(0xFF6B7280)
                        )
                    }
                }

                else -> {

                    items(
                        items = visibleProducts,
                        key = { it.id }
                    ) { product ->

                        ProductCard(
                            product = product,
                            onProductClick = {
                                selectedProductId = product.id
                            },
                            onAddClick = {
                                onAddToCart(product.id)
                            },
                            canAdd = !cartLoading &&
                                    cartError == null &&
                                    (cart[product.id] ?: 0L) < 99L
                        )
                    }
                }
            }

            if (cartError != null) {
                item {
                    Text(
                        text = cartError,
                        color = Color.Red,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }
            }

            if (pendingChanges) {
                item {
                    Text(
                        text = "Saving cart changes...",
                        modifier = Modifier.padding(horizontal = 20.dp),
                        color = Color(0xFF6B7280)
                    )
                }
            }
        }
    }

    // Product details popup
    selectedProduct?.let { product ->

        AlertDialog(
            onDismissRequest = {
                selectedProductId = null
            },
            title = {
                Text(
                    text = product.name,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {

                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {

                    Text(
                        text = product.category,
                        fontWeight = FontWeight.Medium
                    )

                    Text(
                        text = product.description.ifBlank {
                            "No description available."
                        }
                    )

                    Text(
                        text = formatPrice(product.pricePence),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF7C3AED)
                    )
                }
            },
            confirmButton = {

                Button(
                    onClick = {
                        onAddToCart(product.id)
                        selectedProductId = null
                    },
                    enabled = !cartLoading &&
                            cartError == null &&
                            (cart[product.id] ?: 0L) < 99L,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF7C3AED)
                    )
                ) {
                    Text("Add to cart")
                }
            },
            dismissButton = {

                TextButton(
                    onClick = {
                        selectedProductId = null
                    }
                ) {
                    Text("Close")
                }
            }
        )
    }

    // Shopping cart popup
    if (showCart) {

        ShoppingCartDialog(
            products = products,
            cart = cart,
            isLoading = cartLoading || isLoading,
            errorMessage = cartError ?: productError,
            pendingChanges = pendingChanges,
            onIncrease = onAddToCart,
            onDecrease = onDecreaseQuantity,
            onRemove = onRemoveProduct,
            onRetry = onRetry,
            onClose = {
                showCart = false
            }
        )
    }
}

@Composable
private fun DashboardHeader(
    cartCount: Long,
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
            .padding(horizontal = 24.dp, vertical = 28.dp)
    ) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                text = "ShopEase",
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )

            Button(
                onClick = onCartClick,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White.copy(alpha = 0.20f),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = "Cart ($cartCount)",
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Discover more. Shop with ease.",
            fontSize = 15.sp,
            color = Color.White.copy(alpha = 0.9f)
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "A little something\\nfor every day.",
            fontSize = 26.sp,
            lineHeight = 34.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
    }
}

@Composable
private fun ProductCard(
    product: ShopProduct,
    onProductClick: () -> Unit,
    onAddClick: () -> Unit,
    canAdd: Boolean
) {

    val backgroundColor = when (product.category) {
        "Electronics" -> Color(0xFFEDE9FE)
        "Fashion" -> Color(0xFFFCE7F3)
        "Home" -> Color(0xFFDBEAFE)
        "Beauty" -> Color(0xFFFFE4E6)
        "Sports" -> Color(0xFFDCFCE7)
        else -> Color(0xFFE0E7FF)
    }

    Card(
        onClick = onProductClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color.White
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 3.dp
        )
    ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {

            Box(
                modifier = Modifier
                    .size(68.dp)
                    .background(
                        color = backgroundColor,
                        shape = RoundedCornerShape(16.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {

                Text(
                    text = product.label.take(3),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4C1D95)
                )
            }

            Column(
                modifier = Modifier.weight(1f)
            ) {

                Text(
                    text = product.category,
                    fontSize = 12.sp,
                    color = Color(0xFF6B7280)
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = product.name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF172554)
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = formatPrice(product.pricePence),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF7C3AED)
                )
            }

            Button(
                onClick = onAddClick,
                enabled = canAdd,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(0.dp),
                modifier = Modifier.size(48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF7C3AED)
                )
            ) {

                Text(
                    text = "+",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun ShoppingCartDialog(
    products: List<ShopProduct>,
    cart: Map<String, Long>,
    isLoading: Boolean,
    errorMessage: String?,
    pendingChanges: Boolean,
    onIncrease: (String) -> Unit,
    onDecrease: (String) -> Unit,
    onRemove: (String) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit
) {

    val productsById = products.associateBy { it.id }

    val allProductsAvailable = cart.keys.all {
        productsById.containsKey(it)
    }

    // Calculate the shopping cart total
    val totalPrice = cart.entries.sumOf { entry ->

        val product = productsById[entry.key]

        (product?.pricePence ?: 0L) * entry.value
    }

    Dialog(
        onDismissRequest = onClose
    ) {

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = Color.White
        ) {

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 550.dp),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {

                item {

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {

                        Text(
                            text = "My Cart",
                            modifier = Modifier.weight(1f),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF172554)
                        )

                        TextButton(
                            onClick = onClose
                        ) {
                            Text(
                                text = "Close",
                                color = Color(0xFF7C3AED)
                            )
                        }
                    }
                }

                when {

                    isLoading -> {

                        item {
                            CircularProgressIndicator(
                                color = Color(0xFF7C3AED)
                            )
                        }
                    }

                    errorMessage != null -> {

                        item {
                            Text(
                                text = errorMessage,
                                color = Color.Red
                            )

                            Button(onClick = onRetry) {
                                Text("Retry")
                            }
                        }
                    }

                    cart.isEmpty() -> {

                        item {
                            Text(
                                text = "Your shopping cart is empty.",
                                color = Color(0xFF6B7280),
                                modifier = Modifier.padding(vertical = 20.dp)
                            )
                        }
                    }

                    else -> {

                        items(
                            items = cart.keys.toList(),
                            key = { it }
                        ) { productId ->

                            val product = productsById[productId]

                            val quantity = cart[productId] ?: 0L

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = Color(0xFFF5F3FF)
                                )
                            ) {

                                Column(
                                    modifier = Modifier.padding(14.dp)
                                ) {

                                    Text(
                                        text = product?.name
                                            ?: "Unavailable product",
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF172554)
                                    )

                                    if (product != null) {

                                        Spacer(
                                            modifier = Modifier.height(6.dp)
                                        )

                                        Text(
                                            text = formatPrice(
                                                product.pricePence * quantity
                                            ),
                                            color = Color(0xFF7C3AED),
                                            fontWeight = FontWeight.Bold
                                        )

                                        Row(
                                            verticalAlignment =
                                                Alignment.CenterVertically
                                        ) {

                                            TextButton(
                                                onClick = {
                                                    onDecrease(productId)
                                                }
                                            ) {
                                                Text(
                                                    text = "−",
                                                    fontSize = 22.sp,
                                                    color = Color(0xFF7C3AED)
                                                )
                                            }

                                            Text(
                                                text = quantity.toString(),
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF172554)
                                            )

                                            TextButton(
                                                onClick = {
                                                    onIncrease(productId)
                                                },
                                                enabled = quantity < 99L
                                            ) {
                                                Text(
                                                    text = "+",
                                                    fontSize = 22.sp,
                                                    color = Color(0xFF7C3AED)
                                                )
                                            }
                                        }
                                    }

                                    TextButton(
                                        onClick = {
                                            onRemove(productId)
                                        }
                                    ) {

                                        Text(
                                            text = "Remove",
                                            color = Color(0xFFDC2626)
                                        )
                                    }
                                }
                            }
                        }

                        item {

                            if (allProductsAvailable) {

                                Text(
                                    text = "Total: ${formatPrice(totalPrice)}",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF172554)
                                )

                            } else {

                                Text(
                                    text = "Some products are unavailable. " +
                                            "Remove them to calculate the total.",
                                    color = Color(0xFFDC2626)
                                )
                            }
                        }
                    }
                }

                if (pendingChanges) {

                    item {
                        Text(
                            text = "Waiting to save changes...",
                            color = Color(0xFF6B7280)
                        )
                    }
                }

                item {

                    Button(
                        onClick = onClose,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF7C3AED)
                        )
                    ) {
                        Text("Continue shopping")
                    }
                }
            }
        }
    }
}

// Android Studio Jetpack Compose Preview
// Preview uses sample data without connecting to Firebase.
@Preview(
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun DashboardScreenPreview() {

    ShopEaseTheme {

        DashboardContent(
            products = listOf(
                ShopProduct(
                    id = "1",
                    name = "Wireless Headphones",
                    category = "Electronics",
                    pricePence = 2999,
                    description = "High quality wireless headphones.",
                    label = "WH"
                ),
                ShopProduct(
                    id = "2",
                    name = "Everyday Backpack",
                    category = "Fashion",
                    pricePence = 2499,
                    description = "A stylish everyday backpack.",
                    label = "BP"
                ),
                ShopProduct(
                    id = "3",
                    name = "Ceramic Mug",
                    category = "Home",
                    pricePence = 899,
                    description = "A ceramic coffee mug.",
                    label = "CM"
                ),
                ShopProduct(
                    id = "4",
                    name = "Smart Watch",
                    category = "Electronics",
                    pricePence = 4999,
                    description = "A modern smart watch.",
                    label = "SW"
                )
            ),
            cart = mapOf("1" to 2L),
            isLoading = false,
            cartLoading = false,
            productError = null,
            cartError = null,
            pendingChanges = false,
            onAddToCart = {},
            onDecreaseQuantity = {},
            onRemoveProduct = {},
            onRetry = {}
        )
    }
}