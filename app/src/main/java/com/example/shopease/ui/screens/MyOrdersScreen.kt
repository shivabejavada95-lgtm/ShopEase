package com.example.shopease.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import java.math.BigDecimal
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale

// Individual products inside an order
private data class OrderedProduct(
    val productId: String = "",
    val name: String = "",
    val pricePence: Long = 0L,
    val quantity: Long = 0L,
    val subtotalPence: Long = 0L
)

// Complete order information
private data class ShopOrder(
    val orderId: String = "",
    val fullName: String = "",
    val phone: String = "",
    val address: String = "",
    val city: String = "",
    val postcode: String = "",
    val paymentMethod: String = "",
    val status: String = "",
    val totalPence: Long = 0L,
    val deliveryFeePence: Long = 0L,
    val createdAt: Timestamp? = null,
    val items: List<OrderedProduct> = emptyList()
)

// Convert pence into British currency
private fun orderPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

// Convert Firestore timestamp into a readable date
private fun formatOrderDate(timestamp: Timestamp?): String {

    if (timestamp == null) {
        return "Date unavailable"
    }

    val formatter = SimpleDateFormat(
        "dd MMM yyyy, hh:mm a",
        Locale.UK
    )

    return formatter.format(timestamp.toDate())
}

// Main orders screen
// Authenticated user ID is received from MainActivity
@Composable
fun MyOrdersScreen(
    userId: String,
    onBackClick: () -> Unit,
    onContinueShopping: () -> Unit
) {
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
                    text = "Please sign in to view your orders.",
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
        FirestoreOrdersScreen(
            userId = userId,
            onBackClick = onBackClick,
            onContinueShopping = onContinueShopping
        )
    }
}

// Firebase Firestore order functionality
@Composable
private fun FirestoreOrdersScreen(
    userId: String,
    onBackClick: () -> Unit,
    onContinueShopping: () -> Unit
) {
    val db = remember {
        FirebaseFirestore.getInstance()
    }

    // Reference to the current user's orders
    val ordersRef = remember(userId) {
        db.collection("users")
            .document(userId)
            .collection("orders")
    }

    // Store retrieved orders
    var orders by remember {
        mutableStateOf<List<ShopOrder>>(emptyList())
    }

    var isLoading by remember {
        mutableStateOf(true)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    var retryCount by remember {
        mutableStateOf(0)
    }

    // Retrieve orders from Firestore in real time
    DisposableEffect(userId, retryCount) {

        isLoading = true
        errorMessage = null

        val listener = ordersRef
            .orderBy(
                "createdAt",
                Query.Direction.DESCENDING
            )
            .addSnapshotListener { snapshot, error ->

                isLoading = false

                if (error != null || snapshot == null) {

                    errorMessage =
                        "Unable to load your orders. " +
                                "Please check your connection."

                    return@addSnapshotListener
                }

                errorMessage = null

                orders = snapshot.documents.map { document ->

                    // Retrieve purchased products
                    val rawItems = document.get("items") as? List<*>

                    val orderedProducts = rawItems?.mapNotNull { item ->

                        val itemMap = item as? Map<*, *>
                            ?: return@mapNotNull null

                        val pricePence =
                            (itemMap["pricePence"] as? Number)
                                ?.toLong() ?: 0L

                        val quantity =
                            (itemMap["quantity"] as? Number)
                                ?.toLong() ?: 0L

                        OrderedProduct(
                            productId = itemMap["productId"] as? String
                                ?: "",

                            name = itemMap["name"] as? String
                                ?: "Unknown product",

                            pricePence = pricePence,

                            quantity = quantity,

                            subtotalPence =
                                (itemMap["subtotalPence"] as? Number)
                                    ?.toLong()
                                    ?: (pricePence * quantity)
                        )

                    } ?: emptyList()

                    // Retrieve complete order details
                    ShopOrder(
                        orderId = document.id,

                        fullName = document.get("fullName")
                                as? String ?: "",

                        phone = document.get("phone")
                                as? String ?: "",

                        address = document.get("address")
                                as? String ?: "",

                        city = document.get("city")
                                as? String ?: "",

                        postcode = document.get("postcode")
                                as? String ?: "",

                        paymentMethod = document.get("paymentMethod")
                                as? String ?: "Cash on Delivery",

                        status = document.get("status")
                                as? String ?: "Order Placed",

                        totalPence =
                            (document.get("totalPence") as? Number)
                                ?.toLong() ?: 0L,

                        deliveryFeePence =
                            (document.get("deliveryFeePence") as? Number)
                                ?.toLong() ?: 0L,

                        createdAt = document.get("createdAt")
                                as? Timestamp,

                        items = orderedProducts
                    )
                }
            }

        // Remove listener when leaving the screen
        onDispose {
            listener.remove()
        }
    }

    // Display orders user interface
    MyOrdersContent(
        orders = orders,
        isLoading = isLoading,
        errorMessage = errorMessage,
        onBackClick = onBackClick,
        onContinueShopping = onContinueShopping,
        onRetry = {
            retryCount++
        }
    )
}

// My Orders user interface
@Composable
private fun MyOrdersContent(
    orders: List<ShopOrder>,
    isLoading: Boolean,
    errorMessage: String?,
    onBackClick: () -> Unit,
    onContinueShopping: () -> Unit,
    onRetry: () -> Unit
) {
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

            // Orders header
            MyOrdersHeader(
                totalOrders = orders.size,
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
                            fontSize = 16.sp,
                            color = Color(0xFFDC2626)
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

                // Empty orders state
                orders.isEmpty() -> {
                    EmptyOrdersContent(
                        onContinueShopping = onContinueShopping,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Display order history
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(20.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {

                        item {
                            Text(
                                text = "Order History",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF172554)
                            )
                        }

                        // Display individual orders
                        items(
                            items = orders,
                            key = { it.orderId }
                        ) { order ->

                            OrderCard(
                                order = order
                            )
                        }

                        // Continue shopping button
                        item {
                            Button(
                                onClick = onContinueShopping,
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
                                    text = "Continue Shopping",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        item {
                            Spacer(
                                modifier = Modifier.height(8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// My Orders header
@Composable
private fun MyOrdersHeader(
    totalOrders: Int,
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
                vertical = 18.dp
            )
    ) {

        // Back navigation
        TextButton(
            onClick = onBackClick,
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(
                text = "← Back to Home",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White
            )
        }

        Spacer(
            modifier = Modifier.height(8.dp)
        )

        Text(
            text = "My Orders",
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )

        Spacer(
            modifier = Modifier.height(8.dp)
        )

        Text(
            text = "View your orders and delivery details.",
            fontSize = 15.sp,
            color = Color.White.copy(alpha = 0.9f)
        )

        Spacer(
            modifier = Modifier.height(16.dp)
        )

        // Display number of orders
        Surface(
            color = Color.White.copy(alpha = 0.20f),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                text = if (totalOrders == 1) {
                    "1 total order"
                } else {
                    "$totalOrders total orders"
                },
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = 9.dp
                ),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
        }
    }
}

// Individual order card
@Composable
private fun OrderCard(
    order: ShopOrder
) {
    var expanded by rememberSaveable(order.orderId) {
        mutableStateOf(false)
    }

    // Calculate total product quantity
    val totalQuantity = order.items.sumOf {
        it.quantity
    }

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
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {

            // Order ID, date and status
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {

                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Order #${order.orderId.take(8).uppercase()}",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF172554)
                    )

                    Spacer(
                        modifier = Modifier.height(5.dp)
                    )

                    Text(
                        text = formatOrderDate(order.createdAt),
                        fontSize = 12.sp,
                        color = Color(0xFF6B7280)
                    )
                }

                OrderStatusBadge(
                    status = order.status
                )
            }

            HorizontalDivider(
                color = Color(0xFFE5E7EB)
            )

            // Display purchased products
            val visibleProducts = if (expanded) {
                order.items
            } else {
                order.items.take(2)
            }

            visibleProducts.forEach { product ->

                OrderedProductRow(
                    product = product
                )
            }

            // Show remaining product count
            if (!expanded && order.items.size > 2) {
                Text(
                    text = "+ ${order.items.size - 2} more products",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF7C3AED)
                )
            }

            HorizontalDivider(
                color = Color(0xFFE5E7EB)
            )

            // Order total
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {

                Column {
                    Text(
                        text = "Total Amount",
                        color = Color(0xFF6B7280),
                        fontSize = 14.sp
                    )

                    Spacer(
                        modifier = Modifier.height(5.dp)
                    )

                    Text(
                        text = orderPrice(order.totalPence),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF7C3AED)
                    )
                }

                Text(
                    text = if (totalQuantity == 1L) {
                        "1 item"
                    } else {
                        "$totalQuantity items"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF6B7280)
                )
            }

            // Display complete delivery and payment information
            if (expanded) {
                OrderDeliveryDetails(
                    order = order
                )
            }

            // Expand or collapse order details
            OutlinedButton(
                onClick = {
                    expanded = !expanded
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = Color(0xFF7C3AED)
                )
            ) {
                Text(
                    text = if (expanded) {
                        "Hide Details"
                    } else {
                        "View Order Details"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

// Individual purchased product
@Composable
private fun OrderedProductRow(
    product: OrderedProduct
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        // Product initials
        Box(
            modifier = Modifier
                .size(52.dp)
                .background(
                    color = Color(0xFFEDE9FE),
                    shape = RoundedCornerShape(14.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = product.name.take(2).uppercase(Locale.UK),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF6D28D9)
            )
        }

        // Product name and quantity
        Column(
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = product.name,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF172554)
            )

            Spacer(
                modifier = Modifier.height(5.dp)
            )

            Text(
                text = "${orderPrice(product.pricePence)} × ${product.quantity}",
                fontSize = 13.sp,
                color = Color(0xFF6B7280)
            )
        }

        // Product subtotal
        Text(
            text = orderPrice(product.subtotalPence),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF172554)
        )
    }
}

// Order status badge
@Composable
private fun OrderStatusBadge(
    status: String
) {
    val backgroundColor = when (status) {

        "Order Placed" -> Color(0xFFEDE9FE)

        "Processing" -> Color(0xFFFEF3C7)

        "Shipped" -> Color(0xFFDBEAFE)

        "Delivered" -> Color(0xFFDCFCE7)

        "Cancelled" -> Color(0xFFFEE2E2)

        else -> Color(0xFFF3F4F6)
    }

    val textColor = when (status) {

        "Order Placed" -> Color(0xFF7C3AED)

        "Processing" -> Color(0xFF92400E)

        "Shipped" -> Color(0xFF1D4ED8)

        "Delivered" -> Color(0xFF15803D)

        "Cancelled" -> Color(0xFFDC2626)

        else -> Color(0xFF374151)
    }

    Surface(
        color = backgroundColor,
        shape = RoundedCornerShape(12.dp)
    ) {
        Text(
            text = status,
            modifier = Modifier.padding(
                horizontal = 12.dp,
                vertical = 8.dp
            ),
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

// Expanded order delivery information
@Composable
private fun OrderDeliveryDetails(
    order: ShopOrder
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFFF5F3FF)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {

            Text(
                text = "Delivery Details",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4C1D95)
            )

            OrderInformationRow(
                title = "Customer",
                value = order.fullName
            )

            OrderInformationRow(
                title = "Phone",
                value = order.phone
            )

            OrderInformationRow(
                title = "Address",
                value = order.address
            )

            OrderInformationRow(
                title = "City",
                value = order.city
            )

            OrderInformationRow(
                title = "Postcode",
                value = order.postcode
            )

            HorizontalDivider(
                color = Color(0xFFDDD6FE)
            )

            // Payment information
            Text(
                text = "Payment Information",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF4C1D95)
            )

            OrderInformationRow(
                title = "Payment",
                value = order.paymentMethod
            )

            OrderInformationRow(
                title = "Delivery",
                value = if (order.deliveryFeePence == 0L) {
                    "FREE"
                } else {
                    orderPrice(order.deliveryFeePence)
                }
            )

            OrderInformationRow(
                title = "Order total",
                value = orderPrice(order.totalPence)
            )

            OrderInformationRow(
                title = "Order ID",
                value = order.orderId
            )
        }
    }
}

// Reusable order information row
@Composable
private fun OrderInformationRow(
    title: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        Text(
            text = title,
            modifier = Modifier.weight(0.38f),
            fontSize = 14.sp,
            color = Color(0xFF6B7280)
        )

        Text(
            text = value.ifBlank {
                "Not provided"
            },
            modifier = Modifier.weight(0.62f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF172554)
        )
    }
}

// Empty orders screen
@Composable
private fun EmptyOrdersContent(
    onContinueShopping: () -> Unit,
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
                text = "📦",
                fontSize = 48.sp
            )
        }

        Spacer(
            modifier = Modifier.height(24.dp)
        )

        Text(
            text = "No orders yet",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF172554)
        )

        Spacer(
            modifier = Modifier.height(10.dp)
        )

        Text(
            text = "Your orders will appear here after checkout.",
            fontSize = 14.sp,
            color = Color(0xFF6B7280)
        )

        Spacer(
            modifier = Modifier.height(24.dp)
        )

        Button(
            onClick = onContinueShopping,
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

// Jetpack Compose Preview with orders
@Preview(
    name = "My Orders",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun MyOrdersScreenPreview() {
    ShopEaseTheme {
        MyOrdersContent(
            orders = listOf(
                ShopOrder(
                    orderId = "ABC12345",
                    fullName = "Demo Customer",
                    phone = "07700900123",
                    address = "Example Street",
                    city = "Middlesbrough",
                    postcode = "TS1 1AA",
                    paymentMethod = "Cash on Delivery",
                    status = "Order Placed",
                    totalPence = 6897L,
                    deliveryFeePence = 0L,
                    createdAt = Timestamp.now(),
                    items = listOf(
                        OrderedProduct(
                            productId = "1",
                            name = "Wireless Headphones",
                            pricePence = 2999L,
                            quantity = 2L,
                            subtotalPence = 5998L
                        ),
                        OrderedProduct(
                            productId = "2",
                            name = "Ceramic Mug",
                            pricePence = 899L,
                            quantity = 1L,
                            subtotalPence = 899L
                        )
                    )
                ),
                ShopOrder(
                    orderId = "XYZ98765",
                    fullName = "Demo Customer",
                    phone = "07700900123",
                    address = "Example Street",
                    city = "Middlesbrough",
                    postcode = "TS1 1AA",
                    paymentMethod = "Cash on Delivery",
                    status = "Delivered",
                    totalPence = 2499L,
                    deliveryFeePence = 0L,
                    createdAt = Timestamp.now(),
                    items = listOf(
                        OrderedProduct(
                            productId = "3",
                            name = "Everyday Backpack",
                            pricePence = 2499L,
                            quantity = 1L,
                            subtotalPence = 2499L
                        )
                    )
                )
            ),
            isLoading = false,
            errorMessage = null,
            onBackClick = {},
            onContinueShopping = {},
            onRetry = {}
        )
    }
}

// Empty orders preview
@Preview(
    name = "Empty Orders",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun EmptyOrdersScreenPreview() {
    ShopEaseTheme {
        MyOrdersContent(
            orders = emptyList(),
            isLoading = false,
            errorMessage = null,
            onBackClick = {},
            onContinueShopping = {},
            onRetry = {}
        )
    }
}

// Loading orders preview
@Preview(
    name = "Orders Loading",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun OrdersLoadingPreview() {
    ShopEaseTheme {
        MyOrdersContent(
            orders = emptyList(),
            isLoading = true,
            errorMessage = null,
            onBackClick = {},
            onContinueShopping = {},
            onRetry = {}
        )
    }
}