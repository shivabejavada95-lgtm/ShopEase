package com.example.shopease.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID

// Checkout product data model
private data class CheckoutItem(
    val productId: String,
    val name: String,
    val pricePence: Long,
    val quantity: Long
)

// Delivery information data model
private data class DeliveryDetails(
    val fullName: String,
    val phone: String,
    val address: String,
    val city: String,
    val postcode: String
)

// Convert pence into British currency
private fun checkoutPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

// Main checkout screen
// Authenticated user ID is received from MainActivity
@Composable
fun CheckoutScreen(
    userId: String,
    onBackClick: () -> Unit,
    onOrderSuccess: () -> Unit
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
                    text = "Please sign in to continue.",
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
        FirestoreCheckout(
            userId = userId,
            onBackClick = onBackClick,
            onOrderSuccess = onOrderSuccess
        )
    }
}

// Firebase Firestore checkout functionality
@Composable
private fun FirestoreCheckout(
    userId: String,
    onBackClick: () -> Unit,
    onOrderSuccess: () -> Unit
) {
    val db = remember {
        FirebaseFirestore.getInstance()
    }

    // Current user document
    val userRef = remember(userId) {
        db.collection("users")
            .document(userId)
    }

    // Current user's shopping cart
    val cartRef = remember(userId) {
        userRef.collection("cart")
    }

    // Products collection
    val productsRef = remember {
        db.collection("products")
    }

    // Checkout products
    var checkoutItems by remember {
        mutableStateOf<List<CheckoutItem>>(emptyList())
    }

    var isLoading by remember {
        mutableStateOf(true)
    }

    var isPlacingOrder by remember {
        mutableStateOf(false)
    }

    var errorMessage by remember {
        mutableStateOf<String?>(null)
    }

    var orderError by remember {
        mutableStateOf<String?>(null)
    }

    var orderSuccess by rememberSaveable {
        mutableStateOf(false)
    }

    var retryCount by remember {
        mutableStateOf(0)
    }

    // Generate a unique order ID
    val orderId = rememberSaveable(userId) {
        UUID.randomUUID().toString()
    }

    // Prevent navigation while submitting an order
    BackHandler(
        enabled = isPlacingOrder || orderSuccess
    ) {
        if (orderSuccess) {
            onOrderSuccess()
        }
    }

    // Load shopping cart and product details from Firestore
    DisposableEffect(userId, retryCount, orderSuccess) {

        var active = true

        if (!orderSuccess) {

            isLoading = true
            errorMessage = null
            checkoutItems = emptyList()

            cartRef.get(Source.SERVER)
                .addOnSuccessListener { cartSnapshot ->

                    if (!active) {
                        return@addOnSuccessListener
                    }

                    if (cartSnapshot.isEmpty) {

                        checkoutItems = emptyList()
                        isLoading = false

                    } else {

                        productsRef.get(Source.SERVER)
                            .addOnSuccessListener productSuccess@{ productSnapshot ->

                                if (!active) {
                                    return@productSuccess
                                }

                                val products = productSnapshot.documents
                                    .associateBy { it.id }

                                val items = cartSnapshot.documents
                                    .mapNotNull { cartDocument ->

                                        val product =
                                            products[cartDocument.id]
                                                ?: return@mapNotNull null

                                        val quantity =
                                            cartDocument.get("quantity") as? Long
                                                ?: return@mapNotNull null

                                        val price =
                                            product.get("pricePence") as? Long
                                                ?: return@mapNotNull null

                                        val name =
                                            product.get("name") as? String
                                                ?: return@mapNotNull null

                                        val available =
                                            product.get("available") as? Boolean
                                                ?: true

                                        if (
                                            quantity !in 1L..99L ||
                                            price !in 0L..100_000_000L ||
                                            name.isBlank() ||
                                            !available
                                        ) {
                                            return@mapNotNull null
                                        }

                                        CheckoutItem(
                                            productId = cartDocument.id,
                                            name = name,
                                            pricePence = price,
                                            quantity = quantity
                                        )
                                    }

                                if (items.size != cartSnapshot.size()) {

                                    errorMessage =
                                        "Some products are unavailable. " +
                                                "Please check your cart."

                                } else {

                                    checkoutItems = items.sortedBy {
                                        it.name
                                    }
                                }

                                isLoading = false
                            }
                            .addOnFailureListener {
                                if (active) {
                                    isLoading = false

                                    errorMessage =
                                        "Unable to retrieve product details."
                                }
                            }
                    }
                }
                .addOnFailureListener {
                    if (active) {
                        isLoading = false

                        errorMessage =
                            "Unable to load your shopping cart. " +
                                    "Please check your internet connection."
                    }
                }
        } else {
            isLoading = false
        }

        onDispose {
            active = false
        }
    }

    // Save order information into Firestore
    fun placeOrder(deliveryDetails: DeliveryDetails) {

        if (
            isPlacingOrder ||
            orderSuccess ||
            isLoading ||
            checkoutItems.isEmpty()
        ) {
            return
        }

        isPlacingOrder = true
        orderError = null

        // Create an order document for the current user
        val orderRef = userRef
            .collection("orders")
            .document(orderId)

        val itemsToPurchase = checkoutItems.toList()

        // Firestore transaction saves the order and clears purchased items
        db.runTransaction { transaction ->

            // Prevent duplicate orders
            val existingOrder = transaction.get(orderRef)

            if (existingOrder.exists()) {
                return@runTransaction true
            }

            // Verify product prices and cart quantities
            val verifiedItems = itemsToPurchase.map { item ->

                val cartDocument = transaction.get(
                    cartRef.document(item.productId)
                )

                val productDocument = transaction.get(
                    productsRef.document(item.productId)
                )

                val currentQuantity =
                    cartDocument.get("quantity") as? Long

                val currentPrice =
                    productDocument.get("pricePence") as? Long

                val currentName =
                    productDocument.get("name") as? String

                val available =
                    productDocument.get("available") as? Boolean ?: true

                if (
                    !cartDocument.exists() ||
                    !productDocument.exists() ||
                    currentQuantity != item.quantity ||
                    currentPrice != item.pricePence ||
                    currentName != item.name ||
                    !available
                ) {
                    return@runTransaction false
                }

                mapOf(
                    "productId" to item.productId,
                    "name" to item.name,
                    "pricePence" to item.pricePence,
                    "quantity" to item.quantity,
                    "subtotalPence" to item.pricePence * item.quantity
                )
            }

            // Calculate final order total
            val totalPence = itemsToPurchase.sumOf {
                it.pricePence * it.quantity
            }

            // Complete order information
            val orderData = hashMapOf<String, Any>(
                "orderId" to orderId,
                "userId" to userId,
                "fullName" to deliveryDetails.fullName,
                "phone" to deliveryDetails.phone,
                "address" to deliveryDetails.address,
                "city" to deliveryDetails.city,
                "postcode" to deliveryDetails.postcode,
                "items" to verifiedItems,
                "totalPence" to totalPence,
                "deliveryFeePence" to 0L,
                "paymentMethod" to "Cash on Delivery",
                "status" to "Order Placed",
                "createdAt" to FieldValue.serverTimestamp()
            )

            // Save the order
            transaction.set(
                orderRef,
                orderData
            )

            // Remove purchased products from the shopping cart
            itemsToPurchase.forEach { item ->

                transaction.delete(
                    cartRef.document(item.productId)
                )
            }

            true

        }.addOnSuccessListener { success ->

            isPlacingOrder = false

            if (success) {
                orderSuccess = true
            } else {
                orderError =
                    "Your cart or product prices have changed. " +
                            "Please refresh checkout and review your order."
            }

        }.addOnFailureListener {

            isPlacingOrder = false

            orderError =
                "Unable to place your order. " +
                        "Check your internet connection and Firestore permissions."
        }
    }

    // Display checkout user interface
    CheckoutContent(
        checkoutItems = checkoutItems,
        isLoading = isLoading,
        isPlacingOrder = isPlacingOrder || orderSuccess,
        errorMessage = errorMessage,
        onBackClick = onBackClick,
        onRetry = {
            retryCount++
        },
        onPlaceOrder = { deliveryDetails ->
            placeOrder(deliveryDetails)
        }
    )

    // Order success dialog
    if (orderSuccess) {

        AlertDialog(
            onDismissRequest = {},
            containerColor = Color.White,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Order placed successfully!",
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF15803D)
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Thank you for shopping with ShopEase.",
                        color = Color(0xFF374151)
                    )

                    Text(
                        text = "Order ID: ${orderId.take(8).uppercase()}",
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF7C3AED)
                    )

                    Text(
                        text = "You can view your order in My Orders.",
                        color = Color(0xFF6B7280)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onOrderSuccess()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF7C3AED),
                        contentColor = Color.White
                    )
                ) {
                    Text("View My Orders")
                }
            }
        )
    }

    // Order failure dialog
    orderError?.let { message ->

        AlertDialog(
            onDismissRequest = {
                orderError = null
            },
            containerColor = Color.White,
            title = {
                Text(
                    text = "Order unsuccessful",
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
                        orderError = null
                        retryCount++
                    }
                ) {
                    Text(
                        text = "Refresh checkout",
                        color = Color(0xFF7C3AED)
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        orderError = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

// Checkout user interface
@Composable
private fun CheckoutContent(
    checkoutItems: List<CheckoutItem>,
    isLoading: Boolean,
    isPlacingOrder: Boolean,
    errorMessage: String?,
    onBackClick: () -> Unit,
    onRetry: () -> Unit,
    onPlaceOrder: (DeliveryDetails) -> Unit
) {
    // Delivery form input states
    var fullName by rememberSaveable {
        mutableStateOf("")
    }

    var phone by rememberSaveable {
        mutableStateOf("")
    }

    var address by rememberSaveable {
        mutableStateOf("")
    }

    var city by rememberSaveable {
        mutableStateOf("")
    }

    var postcode by rememberSaveable {
        mutableStateOf("")
    }

    var validationError by rememberSaveable {
        mutableStateOf<String?>(null)
    }

    // Calculate total products
    val totalItems = checkoutItems.sumOf {
        it.quantity
    }

    // Calculate order subtotal
    val subtotal = checkoutItems.sumOf {
        it.pricePence * it.quantity
    }

    // Validate delivery information
    fun validateAndPlaceOrder() {

        validationError = when {

            fullName.trim().length !in 2..100 ->
                "Please enter your full name."

            !phone.trim().matches(
                Regex("""^\+?[0-9 ()-]{7,25}$""")
            ) || phone.count { it.isDigit() } !in 7..15 ->
                "Please enter a valid phone number."

            address.trim().length !in 5..250 ->
                "Please enter your delivery address."

            city.trim().length !in 2..80 ->
                "Please enter your city."

            postcode.trim().length !in 5..10 ->
                "Please enter a valid postcode."

            checkoutItems.isEmpty() ->
                "Your cart is empty."

            else -> null
        }

        if (validationError == null && !isPlacingOrder) {

            onPlaceOrder(
                DeliveryDetails(
                    fullName = fullName.trim(),
                    phone = phone.trim(),
                    address = address.trim(),
                    city = city.trim(),
                    postcode = postcode.trim().uppercase(Locale.UK)
                )
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF172554))
            .safeDrawingPadding()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF8F7FC))
        ) {

            // Checkout header
            CheckoutHeader(
                onBackClick = onBackClick,
                enabled = !isPlacingOrder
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

                // Firestore error state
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
                checkoutItems.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(100.dp)
                                .background(
                                    color = Color(0xFFEDE9FE),
                                    shape = RoundedCornerShape(28.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "🛒",
                                fontSize = 44.sp
                            )
                        }

                        Spacer(
                            modifier = Modifier.height(20.dp)
                        )

                        Text(
                            text = "Your cart is empty",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF172554)
                        )

                        Spacer(
                            modifier = Modifier.height(20.dp)
                        )

                        Button(
                            onClick = onBackClick,
                            enabled = !isPlacingOrder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF7C3AED)
                            )
                        ) {
                            Text("Return to cart")
                        }
                    }
                }

                // Checkout form and order details
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {

                        // Delivery details section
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

                                Text(
                                    text = "Delivery Details",
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF172554)
                                )

                                Text(
                                    text = "Where should we deliver your order?",
                                    fontSize = 14.sp,
                                    color = Color(0xFF6B7280)
                                )

                                // Customer name
                                CheckoutTextField(
                                    value = fullName,
                                    label = "Full Name",
                                    enabled = !isPlacingOrder,
                                    onValueChange = {
                                        fullName = it
                                        validationError = null
                                    }
                                )

                                // Customer phone number
                                CheckoutTextField(
                                    value = phone,
                                    label = "Phone Number",
                                    keyboardType = KeyboardType.Phone,
                                    enabled = !isPlacingOrder,
                                    onValueChange = {
                                        phone = it
                                        validationError = null
                                    }
                                )

                                // Customer delivery address
                                CheckoutTextField(
                                    value = address,
                                    label = "Delivery Address",
                                    singleLine = false,
                                    enabled = !isPlacingOrder,
                                    onValueChange = {
                                        address = it
                                        validationError = null
                                    }
                                )

                                // City
                                CheckoutTextField(
                                    value = city,
                                    label = "City",
                                    enabled = !isPlacingOrder,
                                    onValueChange = {
                                        city = it
                                        validationError = null
                                    }
                                )

                                // Postcode
                                CheckoutTextField(
                                    value = postcode,
                                    label = "Postcode",
                                    enabled = !isPlacingOrder,
                                    onValueChange = {
                                        postcode = it.uppercase(Locale.UK)
                                        validationError = null
                                    }
                                )
                            }
                        }

                        // Payment method section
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
                                    .padding(18.dp)
                            ) {

                                Text(
                                    text = "Payment Method",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF172554)
                                )

                                Spacer(
                                    modifier = Modifier.height(12.dp)
                                )

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            color = Color(0xFFF5F3FF),
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {

                                    RadioButton(
                                        selected = true,
                                        onClick = null,
                                        colors = RadioButtonDefaults.colors(
                                            selectedColor = Color(0xFF7C3AED)
                                        )
                                    )

                                    Spacer(
                                        modifier = Modifier.width(12.dp)
                                    )

                                    Column {
                                        Text(
                                            text = "Cash on Delivery",
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF172554)
                                        )

                                        Spacer(
                                            modifier = Modifier.height(4.dp)
                                        )

                                        Text(
                                            text = "Pay when your order arrives.",
                                            fontSize = 13.sp,
                                            color = Color(0xFF6B7280)
                                        )
                                    }
                                }
                            }
                        }

                        // Order summary section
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

                                Text(
                                    text = if (totalItems == 1L) {
                                        "Your Order (1 item)"
                                    } else {
                                        "Your Order ($totalItems items)"
                                    },
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF172554)
                                )

                                // Display products retrieved from Firestore
                                checkoutItems.forEach { item ->

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement =
                                            Arrangement.SpaceBetween,
                                        verticalAlignment =
                                            Alignment.CenterVertically
                                    ) {

                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 12.dp)
                                        ) {
                                            Text(
                                                text = item.name,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFF172554)
                                            )

                                            Spacer(
                                                modifier = Modifier.height(4.dp)
                                            )

                                            Text(
                                                text = "Quantity: ${item.quantity}",
                                                fontSize = 13.sp,
                                                color = Color(0xFF6B7280)
                                            )

                                            Spacer(
                                                modifier = Modifier.height(4.dp)
                                            )

                                            Text(
                                                text = "${checkoutPrice(item.pricePence)} each",
                                                fontSize = 13.sp,
                                                color = Color(0xFF6B7280)
                                            )
                                        }

                                        Text(
                                            text = checkoutPrice(
                                                item.pricePence * item.quantity
                                            ),
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF7C3AED)
                                        )
                                    }

                                    HorizontalDivider(
                                        color = Color(0xFFE5E7EB)
                                    )
                                }

                                // Subtotal
                                CheckoutSummaryRow(
                                    title = "Subtotal",
                                    amount = checkoutPrice(subtotal)
                                )

                                // Free delivery
                                CheckoutSummaryRow(
                                    title = "Delivery Charges",
                                    amount = "FREE"
                                )

                                HorizontalDivider(
                                    color = Color(0xFFE5E7EB)
                                )

                                // Final payable amount
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement =
                                        Arrangement.SpaceBetween,
                                    verticalAlignment =
                                        Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Total Amount",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 19.sp,
                                        color = Color(0xFF172554)
                                    )

                                    Text(
                                        text = checkoutPrice(subtotal),
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 22.sp,
                                        color = Color(0xFF7C3AED)
                                    )
                                }
                            }
                        }

                        // Display form validation errors
                        validationError?.let { message ->

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFFEE2E2)
                            ) {
                                Text(
                                    text = message,
                                    modifier = Modifier.padding(14.dp),
                                    color = Color(0xFFDC2626),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        // Place order button
                        Button(
                            onClick = {
                                validateAndPlaceOrder()
                            },
                            enabled = !isPlacingOrder,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(58.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF7C3AED),
                                contentColor = Color.White,
                                disabledContainerColor = Color(0xFFA78BFA)
                            )
                        ) {
                            if (isPlacingOrder) {

                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )

                                Spacer(
                                    modifier = Modifier.width(12.dp)
                                )

                                Text(
                                    text = "Placing Order...",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )

                            } else {

                                Text(
                                    text = "Place Order • ${checkoutPrice(subtotal)}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp
                                )
                            }
                        }

                        Spacer(
                            modifier = Modifier.height(10.dp)
                        )
                    }
                }
            }
        }
    }
}

// Checkout header
@Composable
private fun CheckoutHeader(
    onBackClick: () -> Unit,
    enabled: Boolean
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

        TextButton(
            onClick = onBackClick,
            enabled = enabled,
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(
                text = "← Back to Cart",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(
            modifier = Modifier.height(8.dp)
        )

        Text(
            text = "Checkout",
            fontSize = 32.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White
        )

        Spacer(
            modifier = Modifier.height(8.dp)
        )

        Text(
            text = "You're one step away from your order.",
            fontSize = 15.sp,
            color = Color.White.copy(alpha = 0.9f)
        )
    }
}

// Reusable checkout input field
@Composable
private fun CheckoutTextField(
    value: String,
    label: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        label = {
            Text(label)
        },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 3,
        minLines = if (singleLine) 1 else 2,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType
        ),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Color(0xFF7C3AED),
            unfocusedBorderColor = Color(0xFFD1D5DB),
            focusedTextColor = Color(0xFF172554),
            unfocusedTextColor = Color(0xFF172554),
            focusedLabelColor = Color(0xFF7C3AED),
            unfocusedLabelColor = Color(0xFF6B7280),
            cursorColor = Color(0xFF7C3AED)
        )
    )
}

// Reusable order summary row
@Composable
private fun CheckoutSummaryRow(
    title: String,
    amount: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = Color(0xFF6B7280),
            fontSize = 15.sp
        )

        Text(
            text = amount,
            fontWeight = FontWeight.SemiBold,
            color = if (amount == "FREE") {
                Color(0xFF15803D)
            } else {
                Color(0xFF172554)
            }
        )
    }
}

// Jetpack Compose Preview
@Preview(
    name = "Checkout Screen",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun CheckoutScreenPreview() {
    ShopEaseTheme {
        CheckoutContent(
            checkoutItems = listOf(
                CheckoutItem(
                    productId = "1",
                    name = "Wireless Headphones",
                    pricePence = 2999L,
                    quantity = 2L
                ),
                CheckoutItem(
                    productId = "2",
                    name = "Everyday Backpack",
                    pricePence = 2499L,
                    quantity = 1L
                ),
                CheckoutItem(
                    productId = "3",
                    name = "Ceramic Mug",
                    pricePence = 899L,
                    quantity = 1L
                )
            ),
            isLoading = false,
            isPlacingOrder = false,
            errorMessage = null,
            onBackClick = {},
            onRetry = {},
            onPlaceOrder = {}
        )
    }
}

// Empty checkout preview
@Preview(
    name = "Empty Checkout",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun EmptyCheckoutPreview() {
    ShopEaseTheme {
        CheckoutContent(
            checkoutItems = emptyList(),
            isLoading = false,
            isPlacingOrder = false,
            errorMessage = null,
            onBackClick = {},
            onRetry = {},
            onPlaceOrder = {}
        )
    }
}

// Loading checkout preview
@Preview(
    name = "Checkout Loading",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun CheckoutLoadingPreview() {
    ShopEaseTheme {
        CheckoutContent(
            checkoutItems = emptyList(),
            isLoading = true,
            isPlacingOrder = false,
            errorMessage = null,
            onBackClick = {},
            onRetry = {},
            onPlaceOrder = {}
        )
    }
}