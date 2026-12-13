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

private object Routes {
    const val LOGIN = "login"
    const val HOME = "home"
    const val DETAILS = "product/{productId}"
    const val CART = "cart"
    const val CHECKOUT = "checkout"
    const val ORDERS = "orders"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent { ShopEaseTheme { ShopEaseApp() } }
    }
}

@Composable
fun ShopEaseApp() {
    val auth = remember { FirebaseAuth.getInstance() }
    var uid by remember { mutableStateOf(auth.currentUser?.uid) }
    var splashDone by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { uid = it.currentUser?.uid }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    if (!splashDone) {
        LaunchedEffect(Unit) {
            delay(2500L)
            splashDone = true
        }
        ShopEaseSplashScreen()
        return
    }

    // Changing accounts replaces the navigation history, including saved form state.
    val account = uid
    key(account) {
        val nav = rememberNavController()
        if (account == null) {
            NavHost(navController = nav, startDestination = Routes.LOGIN) {
                composable(Routes.LOGIN) {
                    LoginPage(onLoginSuccess = { uid = auth.currentUser?.uid })
                }
            }
        } else {
            fun open(route: String) {
                nav.navigate(route) { launchSingleTop = true }
            }
            fun home() {
                nav.popBackStack(Routes.HOME, inclusive = false)
            }
            NavHost(
                navController = nav,
                startDestination = Routes.HOME,
                modifier = Modifier.fillMaxSize()
            ) {
                composable(Routes.HOME) {
                    DashboardScreen(
                        userId = account,
                        onProductClick = { id -> open("product/${Uri.encode(id)}") },
                        onCartClick = { open(Routes.CART) },
                        onOrdersClick = { open(Routes.ORDERS) },
                        onLogout = {
                            auth.signOut()
                            uid = null
                        }
                    )
                }
                composable(
                    route = Routes.DETAILS,
                    arguments = listOf(navArgument("productId") { type = NavType.StringType })
                ) { entry ->
                    ProductDetailsScreen(
                        productId = entry.arguments?.getString("productId").orEmpty(),
                        onBackClick = { nav.popBackStack() },
                        onCartClick = { open(Routes.CART) }
                    )
                }
                composable(Routes.CART) {
                    CartScreen(
                        onBackClick = { nav.popBackStack() },
                        onCheckoutClick = { open(Routes.CHECKOUT) }
                    )
                }
                composable(Routes.CHECKOUT) {
                    CheckoutScreen(
                        onBackClick = { nav.popBackStack() },
                        onOrderSuccess = {
                            nav.navigate(Routes.ORDERS) {
                                popUpTo(Routes.HOME) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    )
                }
                composable(Routes.ORDERS) {
                    MyOrdersScreen(
                        onBackClick = { home() },
                        onContinueShopping = { home() }
                    )
                }
            }
        }
    }
}

@Composable
fun ShopEaseSplashScreen() {
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(
        listOf(Color(0xFF172554), Color(0xFF4338CA), Color(0xFF9333EA), Color(0xFFDB2777))
    ))) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color.White.copy(alpha = 0.07f), size.width * 0.65f,
                Offset(size.width * 0.95f, size.height * 0.12f))
            drawCircle(Color.White.copy(alpha = 0.06f), size.width * 0.55f,
                Offset(size.width * 0.05f, size.height * 0.85f))
        }
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            val shape = RoundedCornerShape(30.dp)
            Box(
                modifier = Modifier.size(112.dp)
                    .background(Color.White.copy(alpha = 0.14f), shape)
                    .border(1.dp, Color.White.copy(alpha = 0.30f), shape),
                contentAlignment = Alignment.Center
            ) { ShoppingBagLogo() }
            Spacer(Modifier.height(28.dp))
            Text("ShopEase", fontSize = 44.sp, fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1).sp, color = Color.White)
            Spacer(Modifier.height(12.dp))
            Text("Discover more. Shop with ease.", fontSize = 16.sp,
                color = Color.White.copy(alpha = 0.90f), textAlign = TextAlign.Center)
            Spacer(Modifier.height(40.dp))
            CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun ShoppingBagLogo() {
    Canvas(Modifier.size(64.dp)) {
        val outline = Stroke(width = 3.dp.toPx())
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(size.width * 0.18f, size.height * 0.32f),
            size = Size(size.width * 0.64f, size.height * 0.56f),
            cornerRadius = CornerRadius(7.dp.toPx(), 7.dp.toPx()),
            style = outline
        )
        drawArc(
            color = Color.White, startAngle = 180f, sweepAngle = 180f, useCenter = false,
            topLeft = Offset(size.width * 0.34f, size.height * 0.10f),
            size = Size(size.width * 0.32f, size.height * 0.44f), style = outline
        )
    }
}
