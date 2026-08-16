package de.hemati.steuerapp.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.hemati.steuerapp.ui.screens.CaptureScreen
import de.hemati.steuerapp.ui.screens.DocumentsScreen
import de.hemati.steuerapp.ui.screens.ReceiptDetailScreen
import de.hemati.steuerapp.ui.screens.ReceiptListScreen
import de.hemati.steuerapp.ui.screens.SettingsScreen
import de.hemati.steuerapp.ui.screens.TaxProfileScreen
import de.hemati.steuerapp.ui.screens.TaxReturnScreen

/** Central route table so string keys are not duplicated across the app. */
object Routes {
    const val LIST = "list"
    const val CAPTURE = "capture"
    const val PROFILE = "profile"
    const val TAX_RETURN = "taxreturn"
    const val SETTINGS = "settings"

    const val RECEIPT_ID_ARG = "receiptId"
    const val DETAIL_PATTERN = "detail/{$RECEIPT_ID_ARG}"

    /**
     * The documents/deadlines screen is keyed by assessment year: its deadlines and
     * its Grundfreibetrag comparison are year-specific, so the year travels in the
     * route rather than being re-derived and risking a mismatch with the year the
     * user picked on the tax-return screen.
     */
    const val TAX_YEAR_ARG = "taxYear"
    const val DOCUMENTS_PATTERN = "documents/{$TAX_YEAR_ARG}"

    fun detail(receiptId: Long): String = "detail/$receiptId"

    fun documents(taxYear: Int): String = "documents/$taxYear"
}

/**
 * Single [NavHost] for the whole app. The receipt list is the start
 * destination; individual screens receive plain navigation lambdas rather than
 * the [NavHostController] itself, keeping them decoupled and previewable.
 */
@Composable
fun AppNavGraph(navController: NavHostController = rememberNavController()) {
    NavHost(navController = navController, startDestination = Routes.LIST) {

        composable(Routes.LIST) {
            ReceiptListScreen(
                onCaptureClick = { navController.navigate(Routes.CAPTURE) },
                onReceiptClick = { id -> navController.navigate(Routes.detail(id)) },
                onProfileClick = { navController.navigate(Routes.PROFILE) },
                onTaxReturnClick = { navController.navigate(Routes.TAX_RETURN) },
                onSettingsClick = { navController.navigate(Routes.SETTINGS) },
            )
        }

        composable(Routes.CAPTURE) {
            CaptureScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenProfile = { navController.navigate(Routes.PROFILE) },
                onReceiptSaved = { id ->
                    // Land on the newly created receipt's detail, replacing capture.
                    navController.navigate(Routes.detail(id)) {
                        popUpTo(Routes.CAPTURE) { inclusive = true }
                    }
                },
            )
        }

        composable(
            route = Routes.DETAIL_PATTERN,
            arguments = listOf(
                navArgument(Routes.RECEIPT_ID_ARG) { type = NavType.LongType },
            ),
        ) { backStackEntry ->
            val receiptId = backStackEntry.arguments?.getLong(Routes.RECEIPT_ID_ARG) ?: -1L
            ReceiptDetailScreen(
                receiptId = receiptId,
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(Routes.PROFILE) {
            TaxProfileScreen(onNavigateBack = { navController.popBackStack() })
        }

        composable(Routes.TAX_RETURN) {
            TaxReturnScreen(
                onNavigateBack = { navController.popBackStack() },
                onOpenDocuments = { year -> navController.navigate(Routes.documents(year)) },
            )
        }

        composable(
            route = Routes.DOCUMENTS_PATTERN,
            arguments = listOf(
                navArgument(Routes.TAX_YEAR_ARG) { type = NavType.IntType },
            ),
        ) { backStackEntry ->
            // No sensible fallback exists for a missing year, so the route contract
            // (IntType, non-nullable) is what guarantees it is there; the elvis is
            // only here because the Bundle API is nullable.
            val year = backStackEntry.arguments?.getInt(Routes.TAX_YEAR_ARG)
                ?: (java.time.LocalDate.now().year - 1)
            DocumentsScreen(
                taxYear = year,
                onNavigateBack = { navController.popBackStack() },
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(onNavigateBack = { navController.popBackStack() })
        }
    }
}
