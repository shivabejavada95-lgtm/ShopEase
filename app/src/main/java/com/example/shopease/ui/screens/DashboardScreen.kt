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
import com.example.shopease.ui.theme.ShopEaseTheme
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
    val label: String = "",
)

// Convert pence into British currency
private fun formatPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

@Composable
fun DashboardScreen(
    userId: String,
    onProductClick: (String) -> Unit,
    onCartClick: () -> Unit,
    onOrdersClick: () -> Unit,
    onLogout: () -> Unit
) {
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
        onProductClick = onProductClick,
        onCartClick = onCartClick,
        onOrdersClick = onOrdersClick,
        onLogout = onLogout,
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
    onProductClick: (String) -> Unit,
    onCartClick: () -> Unit,
    onOrdersClick: () -> Unit,
    onLogout: () -> Unit,
    onRetry: () -> Unit
) {

    var selectedCategory by rememberSaveable {
        mutableStateOf("All")
    }

    var searchQuery by rememberSaveable {
        mutableStateOf("")
    }

    var confirmLogout by remember { mutableStateOf(false) }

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
                    onCartClick = onCartClick,
                    onOrdersClick = onOrdersClick,
                    onLogout = { confirmLogout = true }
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
                                onProductClick(product.id)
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
                item { TextButton(onClick = onRetry) { Text("Retry cart") } }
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

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Sign out of ShopEase?") },
            text = { Text("You can sign back in to view your cart and orders.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    onLogout()
                }) { Text("Sign out") }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun DashboardHeader(
    cartCount: Long,
    onCartClick: () -> Unit,
    onOrdersClick: () -> Unit,
    onLogout: () -> Unit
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

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onOrdersClick) {
                Text("My Orders", color = Color.White, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = onLogout) {
                Text("Sign out", color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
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
                    label = "WH"
                ),
                ShopProduct(
                    id = "2",
                    name = "Everyday Backpack",
                    category = "Fashion",
                    pricePence = 2499,
                    label = "BP"
                ),
                ShopProduct(
                    id = "3",
                    name = "Ceramic Mug",
                    category = "Home",
                    pricePence = 899,
                    label = "CM"
                ),
                ShopProduct(
                    id = "4",
                    name = "Smart Watch",
                    category = "Electronics",
                    pricePence = 4999,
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
            onProductClick = {},
            onCartClick = {},
            onOrdersClick = {},
            onLogout = {},
            onRetry = {}
        )
    }
}
