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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.shopease.network.RetrofitInstance
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Checkout product data model
private data class CheckoutItem(
    val productId: String,
    val name: String,
    val pricePence: Long,
    val quantity: Long,
    val imageUrl: String = "",
    val stock: Int = 0
)

// Delivery information data model
private data class DeliveryDetails(
    val fullName: String,
    val phone: String,
    val address: String,
    val city: String,
    val postcode: String
)

// Order transaction results
private enum class CheckoutResult {
    SUCCESS,
    CART_CHANGED
}

// Convert pence into British currency
private fun checkoutPrice(pricePence: Long): String {
    return NumberFormat.getCurrencyInstance(Locale.UK)
        .format(BigDecimal.valueOf(pricePence, 2))
}

// Wait for Firebase tasks using Kotlin coroutines
private suspend fun <T> Task<T>.awaitCheckoutTask(): T =
    suspendCancellableCoroutine { continuation ->

        addOnSuccessListener { result ->
            if (continuation.isActive) {
                continuation.resume(result)
            }
        }

        addOnFailureListener { exception ->
            if (continuation.isActive) {
                continuation.resumeWithException(exception)
            }
        }

        addOnCanceledListener {
            continuation.cancel()
        }
    }

// Main checkout screen
@Composable
fun CheckoutScreen(
    userId: String,
    onBackClick: () -> Unit,
    onOrderSuccess: () -> Unit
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

// Retrofit and Firebase checkout functionality
@Composable
private fun FirestoreCheckout(
    userId: String,
    onBackClick: () -> Unit,
    onOrderSuccess: () -> Unit
) {
    val db = remember {
        FirebaseFirestore.getInstance()
    }

    val scope = rememberCoroutineScope()

    // Current authenticated user's document
    val userRef = remember(userId) {
        db.collection("users")
            .document(userId)
    }

    // Shopping cart collection
    val cartRef = remember(userId) {
        userRef.collection("cart")
    }

    // Generate a unique order ID
    val orderId = rememberSaveable(userId) {
        UUID.randomUUID().toString()
    }

    // Current order reference
    val orderRef = remember(userId, orderId) {
        userRef.collection("orders")
            .document(orderId)
    }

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
        mutableIntStateOf(0)
    }

    // Prevent back navigation during order submission
    BackHandler(
        enabled = isPlacingOrder || orderSuccess
    ) {
        if (orderSuccess) {
            onOrderSuccess()
        }
    }

    // Retrieve Firebase quantities and Retrofit products
    suspend fun loadCheckoutItems(): List<CheckoutItem> {

        // Retrieve latest shopping cart from Firebase
        val cartSnapshot = cartRef
            .get(Source.SERVER)
            .awaitCheckoutTask()

        if (cartSnapshot.isEmpty) {
            return emptyList()
        }

        // Retrieve product information using Retrofit
        val response = RetrofitInstance.api.getProducts(
            limit = 0
        )

        val apiProducts = response.products
            .filter {
                it.id > 0 &&
                        it.title.isNotBlank() &&
                        it.price.isFinite() &&
                        it.price >= 0 &&
                        it.price <= 1_000_000
            }
            .distinctBy {
                it.id
            }
            .associateBy {
                it.id.toString()
            }

        // Combine Firebase quantities with API products
        val items = cartSnapshot.documents.map { cartDocument ->

            val productId = cartDocument.id

            val quantity = cartDocument.get("quantity") as? Long
                ?: throw IllegalStateException(
                    "Invalid shopping cart quantity."
                )

            val product = apiProducts[productId]
                ?: throw IllegalStateException(
                    "A product is no longer available. " +
                            "Please review your shopping cart."
                )

            // Validate product quantities
            if (quantity !in 1L..99L) {
                throw IllegalStateException(
                    "Invalid product quantity."
                )
            }

            // Validate API stock
            if (
                product.stock <= 0 ||
                quantity > product.stock.toLong()
            ) {
                throw IllegalStateException(
                    "Insufficient stock for ${product.title}. " +
                            "Please update your shopping cart."
                )
            }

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

            CheckoutItem(
                productId = productId,
                name = product.title,
                pricePence = pricePence,
                quantity = quantity,
                imageUrl = imageUrl,
                stock = product.stock
            )
        }

        return items.sortedBy {
            it.name
        }
    }

    // Load checkout information when entering the screen
    LaunchedEffect(userId, retryCount) {

        if (orderSuccess) {
            isLoading = false
            return@LaunchedEffect
        }

        isLoading = true
        errorMessage = null
        checkoutItems = emptyList()

        try {

            // Recover a previously submitted order after screen recreation
            val existingOrder = orderRef
                .get(Source.SERVER)
                .awaitCheckoutTask()

            if (existingOrder.exists()) {

                orderSuccess = true

            } else {

                checkoutItems = loadCheckoutItems()
            }

        } catch (cancelled: CancellationException) {

            throw cancelled

        } catch (exception: IllegalStateException) {

            errorMessage = exception.message
                ?: "Please review your shopping cart."

        } catch (exception: Exception) {

            android.util.Log.e(
                "ShopEaseCheckout",
                "Unable to load checkout",
                exception
            )

            errorMessage =
                "Unable to load checkout information. " +
                        "Please check your internet connection."

        } finally {

            isLoading = false
        }
    }

    // Place an order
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

        val displayedItems = checkoutItems.toList()

        scope.launch {

            try {

                // Check whether the order was already submitted
                val existingOrder = orderRef
                    .get(Source.SERVER)
                    .awaitCheckoutTask()

                if (existingOrder.exists()) {
                    orderSuccess = true
                    return@launch
                }

                // Refresh API products and cart before placing order
                val latestItems = loadCheckoutItems()

                // Check whether prices or quantities have changed
                val displayedProducts = displayedItems.associateBy {
                    it.productId
                }

                val productsChanged =
                    latestItems.size != displayedItems.size ||
                            latestItems.any { latest ->

                                val previous =
                                    displayedProducts[latest.productId]

                                previous == null ||
                                        previous.pricePence != latest.pricePence ||
                                        previous.quantity != latest.quantity ||
                                        previous.name != latest.name
                            }

                if (productsChanged || latestItems.isEmpty()) {

                    checkoutItems = latestItems

                    orderError =
                        "Your shopping cart or product prices have changed. " +
                                "Please review your order again."

                    return@launch
                }

                // Calculate final payable amount
                val totalPence = latestItems.sumOf {
                    it.pricePence * it.quantity
                }

                // Prepare purchased products for Firestore
                val orderedProducts = latestItems.map { item ->

                    mapOf(
                        "productId" to item.productId,
                        "name" to item.name,
                        "pricePence" to item.pricePence,
                        "quantity" to item.quantity,
                        "subtotalPence" to
                                item.pricePence * item.quantity,
                        "imageUrl" to item.imageUrl
                    )
                }

                // Prepare complete order information
                val orderData = hashMapOf<String, Any>(
                    "orderId" to orderId,
                    "userId" to userId,
                    "fullName" to deliveryDetails.fullName,
                    "phone" to deliveryDetails.phone,
                    "address" to deliveryDetails.address,
                    "city" to deliveryDetails.city,
                    "postcode" to deliveryDetails.postcode,
                    "items" to orderedProducts,
                    "totalPence" to totalPence,
                    "deliveryFeePence" to 0L,
                    "paymentMethod" to "Cash on Delivery",
                    "status" to "Order Placed",
                    "createdAt" to FieldValue.serverTimestamp()
                )

                // Save order and remove purchased products atomically
                val result = db.runTransaction { transaction ->

                    // Prevent duplicate orders
                    val orderDocument = transaction.get(orderRef)

                    if (orderDocument.exists()) {
                        return@runTransaction CheckoutResult.SUCCESS
                    }

                    // Verify all cart quantities before writing
                    for (item in latestItems) {

                        val cartDocument = transaction.get(
                            cartRef.document(item.productId)
                        )

                        val currentQuantity =
                            cartDocument.get("quantity") as? Long

                        if (
                            !cartDocument.exists() ||
                            currentQuantity != item.quantity
                        ) {
                            return@runTransaction CheckoutResult.CART_CHANGED
                        }
                    }

                    // Save order into Firebase Firestore
                    transaction.set(
                        orderRef,
                        orderData
                    )

                    // Clear purchased products from shopping cart
                    latestItems.forEach { item ->

                        transaction.delete(
                            cartRef.document(item.productId)
                        )
                    }

                    CheckoutResult.SUCCESS

                }.awaitCheckoutTask()

                when (result) {

                    CheckoutResult.SUCCESS -> {

                        orderSuccess = true
                    }

                    CheckoutResult.CART_CHANGED -> {

                        orderError =
                            "Your shopping cart has changed. " +
                                    "Please refresh checkout."
                    }
                }

            } catch (cancelled: CancellationException) {

                throw cancelled

            } catch (exception: IllegalStateException) {

                orderError = exception.message
                    ?: "Please check your shopping cart."

            } catch (exception: Exception) {

                android.util.Log.e(
                    "ShopEaseCheckout",
                    "Unable to place order",
                    exception
                )

                orderError =
                    "Unable to place your order. " +
                            "Please check your connection and try again."

            } finally {

                isPlacingOrder = false
            }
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
                    onClick = onOrderSuccess,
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
    // Delivery form states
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

    // Calculate total number of products
    val totalItems = checkoutItems.sumOf {
        it.quantity
    }

    // Calculate order amount
    val subtotal = checkoutItems.sumOf {
        it.pricePence * it.quantity
    }

    // Validate delivery form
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
                "Your shopping cart is empty."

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
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CircularProgressIndicator(
                                color = Color(0xFF7C3AED)
                            )

                            Text(
                                text = "Loading checkout...",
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

                        TextButton(
                            onClick = onBackClick
                        ) {
                            Text("Return to Cart")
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

                        Text(
                            text = "🛒",
                            fontSize = 48.sp
                        )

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
                            Text("Return to Cart")
                        }
                    }
                }

                // Checkout form
                else -> {

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp)
                    ) {

                        // Delivery information card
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

                                // Full name
                                CheckoutTextField(
                                    value = fullName,
                                    label = "Full Name",
                                    enabled = !isPlacingOrder,
                                    onValueChange = {
                                        fullName = it
                                        validationError = null
                                    }
                                )

                                // Phone number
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

                                // Delivery address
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

                        // Payment method card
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

                        // Order summary card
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

                                // Display API products
                                checkoutItems.forEach { item ->

                                    CheckoutProductRow(
                                        item = item
                                    )

                                    HorizontalDivider(
                                        color = Color(0xFFE5E7EB)
                                    )
                                }

                                // Shopping subtotal
                                CheckoutSummaryRow(
                                    title = "Subtotal",
                                    amount = checkoutPrice(subtotal)
                                )

                                // Delivery charges
                                CheckoutSummaryRow(
                                    title = "Delivery Charges",
                                    amount = "FREE"
                                )

                                HorizontalDivider(
                                    color = Color(0xFFE5E7EB)
                                )

                                // Final order total
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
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

                        // Delivery form validation error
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

// Display products with actual API images
@Composable
private fun CheckoutProductRow(
    item: CheckoutItem
) {
    var imageFailed by remember(item.imageUrl) {
        mutableStateOf(false)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        // Product image
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(
                    color = Color(0xFFF5F3FF),
                    shape = RoundedCornerShape(14.dp)
                ),
            contentAlignment = Alignment.Center
        ) {

            if (item.imageUrl.isNotBlank() && !imageFailed) {

                AsyncImage(
                    model = item.imageUrl,
                    contentDescription = item.name,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(5.dp),
                    contentScale = ContentScale.Fit,
                    onError = {
                        imageFailed = true
                    }
                )

            } else {

                Text(
                    text = item.name.take(2).uppercase(Locale.UK),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF7C3AED)
                )
            }
        }

        // Product information
        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                text = item.name,
                fontSize = 15.sp,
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

        // Product subtotal
        Text(
            text = checkoutPrice(
                item.pricePence * item.quantity
            ),
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = Color(0xFF7C3AED)
        )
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

// Reusable delivery form input field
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

// Jetpack Compose checkout preview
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
                    name = "Essence Mascara Lash Princess",
                    pricePence = 999L,
                    quantity = 2L,
                    stock = 99
                ),
                CheckoutItem(
                    productId = "2",
                    name = "Eyeshadow Palette with Mirror",
                    pricePence = 1999L,
                    quantity = 1L,
                    stock = 45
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