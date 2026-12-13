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
import com.google.firebase.auth.FirebaseAuth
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

// Convert prices into British currency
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

@Composable
fun MyOrdersScreen(
    onBackClick: () -> Unit,
    onContinueShopping: () -> Unit
) {

    val auth = remember {
        FirebaseAuth.getInstance()
    }

    var userId by remember {
        mutableStateOf(auth.currentUser?.uid)
    }

    // Monitor the currently logged-in user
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

    if (currentUserId == null) {

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {

            Text(
                text = "Please sign in to view your orders."
            )
        }

        return
    }

    key(currentUserId) {

        FirestoreOrdersScreen(
            userId = currentUserId,
            onBackClick = onBackClick,
            onContinueShopping = onContinueShopping
        )
    }
}

@Composable
private fun FirestoreOrdersScreen(
    userId: String,
    onBackClick: () -> Unit,
    onContinueShopping: () -> Unit
) {

    val db = remember {
        FirebaseFirestore.getInstance()
    }

    // Retrieve orders belonging to the logged-in user
    val ordersRef = remember(userId) {

        db.collection("users")
            .document(userId)
            .collection("orders")
    }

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

    // Fetch orders in real time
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

                if (error != null) {

                    errorMessage =
                        "Unable to retrieve your orders. " +
                                "Please check your connection."

                    return@addSnapshotListener
                }

                orders = snapshot?.documents
                    ?.map { document ->

                        // Retrieve products saved inside each order
                        val rawItems = document.get("items")
                                as? List<*>
                            ?: emptyList<Any>()

                        val orderedProducts = rawItems.mapNotNull { item ->

                            val product = item as? Map<*, *>
                                ?: return@mapNotNull null

                            OrderedProduct(
                                productId =
                                    product["productId"] as? String ?: "",

                                name =
                                    product["name"] as? String
                                        ?: "Product",

                                pricePence =
                                    (product["pricePence"] as? Number)
                                        ?.toLong() ?: 0L,

                                quantity =
                                    (product["quantity"] as? Number)
                                        ?.toLong() ?: 0L,

                                subtotalPence =
                                    (product["subtotalPence"] as? Number)
                                        ?.toLong() ?: 0L
                            )
                        }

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
                                    as? String ?: "Unavailable",

                            status = document.get("status")
                                    as? String ?: "Status unavailable",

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
                    ?: emptyList()
            }

        // Remove listener when leaving this screen
        onDispose {
            listener.remove()
        }
    }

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

            // Orders screen header
            MyOrdersHeader(
                totalOrders = orders.size,
                onBackClick = onBackClick
            )

            when {

                isLoading -> {

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {

                        CircularProgressIndicator(
                            color = Color(0xFF7C3AED),
                            strokeWidth = 3.dp
                        )
                    }
                }

                errorMessage != null -> {

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        horizontalAlignment =
                            Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {

                        Text(
                            text = errorMessage,
                            fontSize = 16.sp,
                            color = Color(0xFFDC2626)
                        )

                        Spacer(
                            modifier = Modifier.height(18.dp)
                        )

                        Button(
                            onClick = onRetry,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF7C3AED)
                            ),
                            shape = RoundedCornerShape(14.dp)
                        ) {

                            Text("Try again")
                        }
                    }
                }

                orders.isEmpty() -> {

                    EmptyOrdersContent(
                        onContinueShopping = onContinueShopping,
                        modifier = Modifier.weight(1f)
                    )
                }

                else -> {

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(20.dp),
                        verticalArrangement =
                            Arrangement.spacedBy(18.dp)
                    ) {

                        item {

                            Text(
                                text = "Order History",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF172554)
                            )
                        }

                        // Display actual Firestore orders
                        items(
                            items = orders,
                            key = { order -> order.orderId }
                        ) { order ->

                            OrderCard(
                                order = order
                            )
                        }

                        item {

                            Button(
                                onClick = onContinueShopping,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF7C3AED)
                                )
                            ) {

                                Text(
                                    text = "Continue Shopping",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(
                                modifier = Modifier.height(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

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
            .padding(horizontal = 20.dp, vertical = 20.dp)
    ) {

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
            modifier = Modifier.height(10.dp)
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
            modifier = Modifier.height(18.dp)
        )

        Surface(
            color = Color.White.copy(alpha = 0.18f),
            shape = RoundedCornerShape(14.dp)
        ) {

            Text(
                text = "$totalOrders total orders",
                modifier = Modifier.padding(
                    horizontal = 18.dp,
                    vertical = 10.dp
                ),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun OrderCard(
    order: ShopOrder
) {

    var expanded by rememberSaveable(order.orderId) {
        mutableStateOf(false)
    }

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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {

            // Order ID and date
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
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

            // Product information
            order.items.take(
                if (expanded) order.items.size else 2
            ).forEach { product ->

                OrderedProductRow(
                    product = product
                )
            }

            if (!expanded && order.items.size > 2) {

                Text(
                    text = "+ ${order.items.size - 2} more products",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF7C3AED)
                )
            }

            HorizontalDivider(
                color = Color(0xFFE5E7EB)
            )

            // Order total
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {

                Column {

                    Text(
                        text = "Total Amount",
                        color = Color(0xFF6B7280),
                        fontSize = 13.sp
                    )

                    Spacer(
                        modifier = Modifier.height(4.dp)
                    )

                    Text(
                        text = orderPrice(order.totalPence),
                        fontSize = 23.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF7C3AED)
                    )
                }

                Text(
                    text = "$totalQuantity items",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF6B7280)
                )
            }

            // Expanded delivery and payment details
            if (expanded) {

                OrderDeliveryDetails(
                    order = order
                )
            }

            OutlinedButton(
                onClick = {
                    expanded = !expanded
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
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
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun OrderedProductRow(
    product: OrderedProduct
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {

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
                text = product.name.take(2).uppercase(),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF6D28D9)
            )
        }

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
                modifier = Modifier.height(4.dp)
            )

            Text(
                text = "${orderPrice(product.pricePence)} × ${product.quantity}",
                fontSize = 13.sp,
                color = Color(0xFF6B7280)
            )
        }

        Text(
            text = orderPrice(product.subtotalPence),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF172554)
        )
    }
}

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
                horizontal = 10.dp,
                vertical = 7.dp
            ),
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun OrderDeliveryDetails(
    order: ShopOrder
) {

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(0xFFF5F3FF)
        )
    ) {

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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

@Composable
private fun OrderInformationRow(
    title: String,
    value: String
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {

        Text(
            text = title,
            modifier = Modifier.weight(0.4f),
            fontSize = 13.sp,
            color = Color(0xFF6B7280)
        )

        Text(
            text = value,
            modifier = Modifier.weight(0.6f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF172554)
        )
    }
}

@Composable
private fun EmptyOrdersContent(
    onContinueShopping: () -> Unit,
    modifier: Modifier = Modifier
) {

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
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
            fontSize = 25.sp,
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
                containerColor = Color(0xFF7C3AED)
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

// Jetpack Compose Preview only
@Preview(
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
                    address = "Example Street",
                    city = "Middlesbrough",
                    postcode = "TS1 1AA",
                    paymentMethod = "Cash on Delivery",
                    status = "Order Placed",
                    totalPence = 6897L,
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