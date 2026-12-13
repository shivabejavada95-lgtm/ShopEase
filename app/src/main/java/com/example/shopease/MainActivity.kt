package com.example.shopease

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.shopease.ui.screens.CartScreen
import com.example.shopease.ui.screens.CheckoutScreen
import com.example.shopease.ui.screens.DashboardScreen
import com.example.shopease.ui.screens.LoginPage
import com.example.shopease.ui.screens.MyOrdersScreen
import com.example.shopease.ui.screens.ProductDetailsScreen
import com.example.shopease.ui.theme.ShopEaseTheme
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.delay

// Application navigation routes
private object Routes {

    const val LOGIN = "login"

    const val HOME = "home"

    const val DETAILS = "product/{productId}"

    const val CART = "cart"

    const val CHECKOUT = "checkout"

    const val ORDERS = "orders"
}

// Main Android activity
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Enable edge-to-edge display
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.dark(
                android.graphics.Color.TRANSPARENT
            )
        )

        // Apply ShopEase application theme
        setContent {
            ShopEaseTheme {
                ShopEaseApp()
            }
        }
    }
}

// Main application navigation and authentication
@Composable
fun ShopEaseApp() {

    // Initialise Firebase Authentication
    val auth = remember {
        FirebaseAuth.getInstance()
    }

    // Retrieve the currently authenticated user
    var uid by remember {
        mutableStateOf(auth.currentUser?.uid)
    }

    // Manage splash screen visibility
    var splashDone by rememberSaveable {
        mutableStateOf(false)
    }

    // Monitor Firebase authentication changes
    DisposableEffect(auth) {

        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->

            uid = firebaseAuth.currentUser?.uid
        }

        auth.addAuthStateListener(listener)

        // Remove listener when leaving the composition
        onDispose {
            auth.removeAuthStateListener(listener)
        }
    }

    // Display splash screen for 2.5 seconds
    if (!splashDone) {

        LaunchedEffect(Unit) {
            delay(2500L)
            splashDone = true
        }

        ShopEaseSplashScreen()

        return
    }

    // Current authenticated account
    val account = uid

    // Reset navigation history when the account changes
    key(account) {

        val navController = rememberNavController()

        // Show login screen when the user is signed out
        if (account == null) {

            NavHost(
                navController = navController,
                startDestination = Routes.LOGIN,
                modifier = Modifier.fillMaxSize()
            ) {

                // Login and registration screen
                composable(Routes.LOGIN) {

                    LoginPage(
                        onLoginSuccess = {
                            uid = auth.currentUser?.uid
                        }
                    )
                }
            }

        } else {

            // Navigate without creating duplicate destinations
            fun open(route: String) {

                navController.navigate(route) {
                    launchSingleTop = true
                }
            }

            // Return to dashboard
            fun home() {

                navController.popBackStack(
                    route = Routes.HOME,
                    inclusive = false
                )
            }

            // Navigation for authenticated users
            NavHost(
                navController = navController,
                startDestination = Routes.HOME,
                modifier = Modifier.fillMaxSize()
            ) {

                // -------------------------------
                // Dashboard screen
                // -------------------------------

                composable(Routes.HOME) {

                    DashboardScreen(
                        userId = account,

                        onProductClick = { productId ->

                            if (productId.isNotBlank()) {

                                open(
                                    "product/${Uri.encode(productId)}"
                                )
                            }
                        },

                        onCartClick = {
                            open(Routes.CART)
                        },

                        onOrdersClick = {
                            open(Routes.ORDERS)
                        },

                        onLogout = {

                            auth.signOut()

                            uid = null
                        }
                    )
                }

                // -------------------------------
                // Product details screen
                // -------------------------------

                composable(
                    route = Routes.DETAILS,

                    arguments = listOf(
                        navArgument("productId") {
                            type = NavType.StringType
                        }
                    )

                ) { backStackEntry ->

                    val productId = backStackEntry.arguments
                        ?.getString("productId")
                        .orEmpty()

                    ProductDetailsScreen(
                        userId = account,

                        productId = productId,

                        onBackClick = {
                            navController.popBackStack()
                        },

                        onCartClick = {
                            open(Routes.CART)
                        }
                    )
                }

                // -------------------------------
                // Shopping cart screen
                // -------------------------------

                composable(Routes.CART) {

                    CartScreen(
                        userId = account,

                        onBackClick = {
                            navController.popBackStack()
                        },

                        onCheckoutClick = {
                            open(Routes.CHECKOUT)
                        }
                    )
                }

                // -------------------------------
                // Checkout screen
                // -------------------------------

                composable(Routes.CHECKOUT) {

                    CheckoutScreen(
                        userId = account,

                        onBackClick = {
                            navController.popBackStack()
                        },

                        onOrderSuccess = {

                            // Clear cart and checkout navigation history
                            // Navigate directly to My Orders
                            navController.navigate(Routes.ORDERS) {

                                popUpTo(Routes.HOME) {
                                    inclusive = false
                                }

                                launchSingleTop = true
                            }
                        }
                    )
                }

                // -------------------------------
                // My Orders screen
                // -------------------------------

                composable(Routes.ORDERS) {

                    MyOrdersScreen(
                        userId = account,

                        onBackClick = {
                            home()
                        },

                        onContinueShopping = {
                            home()
                        }
                    )
                }
            }
        }
    }
}

// ShopEase splash screen
@Composable
fun ShopEaseSplashScreen() {

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF172554),
                        Color(0xFF4338CA),
                        Color(0xFF9333EA),
                        Color(0xFFDB2777)
                    )
                )
            )
    ) {

        // Decorative background circles
        Canvas(
            modifier = Modifier.fillMaxSize()
        ) {

            drawCircle(
                color = Color.White.copy(alpha = 0.07f),
                radius = size.width * 0.65f,
                center = Offset(
                    x = size.width * 0.95f,
                    y = size.height * 0.12f
                )
            )

            drawCircle(
                color = Color.White.copy(alpha = 0.06f),
                radius = size.width * 0.55f,
                center = Offset(
                    x = size.width * 0.05f,
                    y = size.height * 0.85f
                )
            )
        }

        // Splash screen content
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {

            val shape = RoundedCornerShape(30.dp)

            // Application logo container
            Box(
                modifier = Modifier
                    .size(112.dp)
                    .background(
                        color = Color.White.copy(alpha = 0.14f),
                        shape = shape
                    )
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.30f),
                        shape = shape
                    ),
                contentAlignment = Alignment.Center
            ) {

                ShoppingBagLogo()
            }

            Spacer(
                modifier = Modifier.height(28.dp)
            )

            // Application name
            Text(
                text = "ShopEase",
                fontSize = 44.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1).sp,
                color = Color.White
            )

            Spacer(
                modifier = Modifier.height(12.dp)
            )

            // Application tagline
            Text(
                text = "Discover more. Shop with ease.",
                fontSize = 16.sp,
                color = Color.White.copy(alpha = 0.90f),
                textAlign = TextAlign.Center
            )

            Spacer(
                modifier = Modifier.height(40.dp)
            )

            // Loading indicator
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                color = Color.White,
                strokeWidth = 2.dp
            )
        }
    }
}

// Custom shopping bag logo using Jetpack Compose Canvas
@Composable
private fun ShoppingBagLogo() {

    Canvas(
        modifier = Modifier.size(64.dp)
    ) {

        val outline = Stroke(
            width = 3.dp.toPx()
        )

        // Shopping bag body
        drawRoundRect(
            color = Color.White,

            topLeft = Offset(
                x = size.width * 0.18f,
                y = size.height * 0.32f
            ),

            size = Size(
                width = size.width * 0.64f,
                height = size.height * 0.56f
            ),

            cornerRadius = CornerRadius(
                x = 7.dp.toPx(),
                y = 7.dp.toPx()
            ),

            style = outline
        )

        // Shopping bag handle
        drawArc(
            color = Color.White,

            startAngle = 180f,

            sweepAngle = 180f,

            useCenter = false,

            topLeft = Offset(
                x = size.width * 0.34f,
                y = size.height * 0.10f
            ),

            size = Size(
                width = size.width * 0.32f,
                height = size.height * 0.44f
            ),

            style = outline
        )
    }
}

// Jetpack Compose splash screen preview
@Preview(
    name = "ShopEase Splash Screen",
    showBackground = true,
    showSystemUi = true
)
@Composable
private fun ShopEaseSplashScreenPreview() {

    ShopEaseTheme {
        ShopEaseSplashScreen()
    }
}