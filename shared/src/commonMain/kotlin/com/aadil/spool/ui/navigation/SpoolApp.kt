package com.aadil.spool.ui.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import spool.shared.generated.resources.*
import com.aadil.spool.utils.PlatformBackHandler
import com.aadil.spool.ui.common.SpoolAppBar
import com.aadil.spool.ui.screens.dashboard.DashboardScreen
import com.aadil.spool.ui.screens.fitcheck.FitCheckScreen

import com.aadil.spool.feature.dashboard.FitCheckViewModel
import com.aadil.spool.feature.dashboard.DashboardViewModel
import com.aadil.spool.ui.screens.details.SpoolDetailsScreen
import com.aadil.spool.feature.details.SpoolDetailsViewModel
import com.aadil.spool.ui.screens.entry.SpoolEntryScreen
import com.aadil.spool.feature.entry.SpoolEntryViewModel
import com.aadil.spool.ui.screens.history.PrintHistoryScreen
import com.aadil.spool.feature.history.PrintHistoryViewModel
import com.aadil.spool.ui.screens.settings.InventoryRecoveryScreen
import com.aadil.spool.ui.screens.settings.InventoryConflictsScreen
import com.aadil.spool.ui.screens.settings.AccountScreen
import com.aadil.spool.feature.settings.AnalyticsViewModel
import com.aadil.spool.ui.screens.settings.AnalyticsScreen
import com.aadil.spool.ui.screens.settings.AnalyticsConsentDialog
import com.aadil.spool.ui.screens.settings.AboutScreen
import com.aadil.spool.ui.screens.settings.HelpScreen
import com.aadil.spool.feature.settings.SpoolSettingsViewModel
import com.aadil.spool.ui.screens.splash.SplashScreen
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import com.aadil.spool.core.data.repository.NotificationPreferencesRepository
import com.aadil.spool.core.data.repository.InventorySession
import com.aadil.spool.core.data.repository.SpoolRepository
import com.aadil.spool.notifications.NotificationPoster
import com.aadil.spool.notifications.runLowStockCheck

@OptIn(org.jetbrains.compose.resources.ExperimentalResourceApi::class)
@Composable
fun MySpoolApp(modifier: Modifier = Modifier, initialSpoolId: Int? = null) {

    // Define ViewModels
    val dashboardViewModel: DashboardViewModel = koinViewModel()
    val spoolDetailsViewModel: SpoolDetailsViewModel = koinViewModel()
    val printHistoryViewModel: PrintHistoryViewModel = koinViewModel()
    val spoolSettingsViewModel: SpoolSettingsViewModel = koinViewModel()

    val analyticsViewModel: AnalyticsViewModel = koinViewModel()
    val analyticsConsent by analyticsViewModel.consent.collectAsStateWithLifecycle()
    val analyticsPromptDismissed by analyticsViewModel.promptDismissed.collectAsStateWithLifecycle()

    // Dashboard
    val dashboardState by dashboardViewModel.uiState.collectAsStateWithLifecycle()

    // Details
    val spoolDetails by spoolDetailsViewModel.spoolDetails.collectAsStateWithLifecycle()
    val spoolDeletionCompleted by spoolDetailsViewModel.deleteCompleted.collectAsStateWithLifecycle()
    val spoolDeletionFailed by spoolDetailsViewModel.deleteError.collectAsStateWithLifecycle()
    val archiveBusy by spoolDetailsViewModel.archiveBusy.collectAsStateWithLifecycle()
    val archiveError by spoolDetailsViewModel.archiveError.collectAsStateWithLifecycle()
    val printUiState by spoolDetailsViewModel.printObjectUiState.collectAsStateWithLifecycle()
    val printError by spoolDetailsViewModel.isError.collectAsStateWithLifecycle()
    val isPrintErrorState = when (printError) {
        "INSUFFICIENT_STOCK" -> stringResource(Res.string.print_insufficient_stock)
        "REQUIRED_FIELDS" -> stringResource(Res.string.print_required_fields)
        "SAVE_FAILED" -> stringResource(Res.string.print_save_failed)
        "ARCHIVED_ROLL" -> stringResource(Res.string.archive_restore_before_print)
        else -> null
    }


    // Print History
    val spoolPrintUsageHistoryDetails by printHistoryViewModel.spoolPrintUsageHistoryDetails.collectAsStateWithLifecycle()

    val historyDeletionFailed by printHistoryViewModel.deletionFailed.collectAsStateWithLifecycle()

    val inventorySession = koinInject<InventorySession>()
    val deletingOwners by inventorySession.deletingOwners.collectAsStateWithLifecycle()
    val deletionPending = inventorySession.scope.value?.ownerId in deletingOwners
    val guestCount by inventorySession.guestSpoolCount.collectAsStateWithLifecycle(initialValue = 0)

    // Settings
    val selectedCurrency by spoolSettingsViewModel.selectedCurrency.collectAsStateWithLifecycle()

    // Navigation
    val backStack = rememberNavBackStack(
        configuration = SavedStateConfiguration {
            serializersModule = spoolNavigationSerializers
        },
        Routes.Splash
    )

    // It safely removes the screens from the backstack when the back button is pressed.
    // without the crash if the user presses the back button twice.
    val safePopBackStack: () -> Unit = {
        if (!deletionPending && backStack.lastOrNull() == Routes.Dashboard && dashboardState.showArchived) {
            dashboardViewModel.showArchived(false)
        } else if (!deletionPending && backStack.size > 1) {
            backStack.removeLastOrNull()
        }
    }

    var aboutLibsJson by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        try {
            aboutLibsJson = Res.readBytes("files/aboutlibraries.json").decodeToString()
        } catch (e: Exception) {
            aboutLibsJson = ""
        }
    }

    // Low-stock check on every app open (periodic WorkManager check covers background).
    val spoolRepository = koinInject<SpoolRepository>()
    val alertRepository = koinInject<NotificationPreferencesRepository>()
    val poster = koinInject<NotificationPoster>()
    LaunchedEffect(Unit) {
        runLowStockCheck(spoolRepository, alertRepository, poster)
    }

    // Notification tap -> deep link to the spool. Skipped while still on splash;
    // the splash transition handles that case.
    LaunchedEffect(initialSpoolId) {
        val id = initialSpoolId ?: return@LaunchedEffect
        if (backStack.lastOrNull() !is Routes.Splash && spoolRepository.getSpool(id).first() != null) {
            backStack.add(Routes.SpoolDetails(id))
        }
    }

    if (backStack.lastOrNull() == Routes.Dashboard && dashboardState.loaded && dashboardState.brands.isNotEmpty() && analyticsConsent.loaded &&
        analyticsConsent.available && analyticsConsent.choice == null && !analyticsPromptDismissed && !deletionPending) {
        AnalyticsConsentDialog(analyticsViewModel)
    }

    NavDisplay(
        // Keep pending deletion on Account instead of accepting edits that cannot be saved.
        backStack = if (deletionPending) listOf(Routes.Account) else backStack,
        onBack = safePopBackStack,
        modifier = modifier,
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator()
        ),
        entryProvider = entryProvider {

            // Splash Screen Entry
            entry<Routes.Splash> {
                SplashScreen()
                LaunchedEffect(Unit) {
                    spoolRepository.getAllSpoolsStream().first()
                    if (initialSpoolId != null && spoolRepository.getSpool(initialSpoolId).first() != null) {
                        // Cold links need a destination to return to.
                        backStack.add(Routes.Dashboard)
                        backStack.add(Routes.SpoolDetails(initialSpoolId))
                    } else {
                        backStack.add(Routes.Dashboard)
                    }
                    backStack.remove(Routes.Splash)
                }
            }

            // Dashboard Screen Entry
            entry<Routes.Dashboard> {
                PlatformBackHandler(enabled = backStack.size == 1,
                    onBack = if (dashboardState.showArchived) ({ dashboardViewModel.showArchived(false) }) else null)

                DashboardScreen(
                    onFabClick = {
                        backStack.add(Routes.SpoolEntry(id = 0))
                    },
                    onCardClick = { id ->
                        backStack.add(Routes.SpoolDetails(id))
                    },
                    guestInventoryCount = if (inventorySession.scope.value?.ownerId?.isNotEmpty() == true) guestCount else 0,
                    listOfSpools = dashboardState.spools,
                    listOfUniqueBrandStrings = dashboardState.brands,
                    listOfUniqueMaterialTypeStrings = dashboardState.materials,
                    listOfUniqueColorHex = dashboardState.colors,
                    colorLabels = dashboardState.colorLabels,
                    onFilterStringClick = { filterString, filterType ->
                        dashboardViewModel.applyFilter(
                            filterValue = filterString,
                            type = filterType
                        )
                    },
                    onCurrencyStringClick = { currencyCode ->
                        spoolSettingsViewModel.saveCurrency(currencyCode)
                    },
                    showArchived = dashboardState.showArchived,
                    onArchiveModeChange = dashboardViewModel::showArchived,
                    filters = dashboardState.filters,
                    isLoading = !dashboardState.loaded,
                    sort = dashboardState.sort,
                    onSortChange = dashboardViewModel::sortBy,
                    selectedCurrency = selectedCurrency,
                    onAccountClick = { backStack.add(Routes.Account) },
                    onPrivacyClick = { backStack.add(Routes.AnalyticsPrivacy) },
                    onAboutClick = {
                        backStack.add(Routes.About)
                    },
                    onHelpClick = {
                        backStack.add(Routes.Help)
                    },
                    onFitCheckClick = {
                        backStack.add(Routes.FitCheck())
                    }
                )
            }

            entry<Routes.InventoryRecovery> {
                InventoryRecoveryScreen(navigateUp = safePopBackStack)
            }

            entry<Routes.InventoryConflicts> {
                InventoryConflictsScreen(navigateUp = safePopBackStack)
            }

            entry<Routes.Account> {
                AccountScreen(navigateUp = safePopBackStack, reviewConflicts = { backStack.add(Routes.InventoryConflicts) },
                    openRecovery = { backStack.add(Routes.InventoryRecovery) })
            }

            // Entry Screen Entry
            entry<Routes.SpoolEntry> { entry ->
                val spoolEntryViewModel: SpoolEntryViewModel = koinViewModel()
                val spoolEntryUiState by spoolEntryViewModel.spoolEntryUiState.collectAsStateWithLifecycle()
                val entryError by spoolEntryViewModel.error.collectAsStateWithLifecycle()
                val isSaving by spoolEntryViewModel.isSaving.collectAsStateWithLifecycle()
                val isLoading by spoolEntryViewModel.isLoading.collectAsStateWithLifecycle()
                val saveCompleted by spoolEntryViewModel.saveCompleted.collectAsStateWithLifecycle()
                LaunchedEffect(entry.id) { spoolEntryViewModel.loadSpool(entry.id, selectedCurrency) }
                LaunchedEffect(saveCompleted) {
                    if (saveCompleted) safePopBackStack()
                }
                SpoolEntryScreen(
                    onNavigateUp = {
                        safePopBackStack()
                    },
                    uiState = spoolEntryUiState,
                    onMeasuredWeight = spoolEntryViewModel::applyScaleMeasurement,
                    onBrandValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(brand = newValue) }
                    },
                    onMaterialValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(material = newValue) }
                    },
                    onPriceValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(price = newValue) }
                    },
                    onCurrencyChange = { value -> spoolEntryViewModel.update { copy(currencyCode = value) } },
                    onAddedCurrencyChange = { value -> spoolEntryViewModel.update { copy(addedCurrencyCode = value) } },
                    onInitialWeightValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(totalWeight = newValue) }
                    },
                    onColorNameChange = { newValue ->
                        spoolEntryViewModel.update { copy(colorName = newValue) }
                    },
                    onColorValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(colorHex = newValue) }
                    },
                    onCurrentWeightValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(currentWeight = newValue) }
                    },
                    onNozzleTempValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(tempNozzle = newValue) }
                    },
                    onBedTempValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(tempBed = newValue) }
                    },
                    onNoteValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(note = newValue) }
                    },
                    onAddedWeightValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(addedWeight = newValue) }
                    },
                    onAddedPriceValueChange = { newValue ->
                        spoolEntryViewModel.update { copy(addedPrice = newValue) }
                    },
                    onSaveOrUpdateClick = {
                        spoolEntryViewModel.saveOrUpdateSpool(entry.id)
                    },
                    selectedColor = spoolEntryUiState.colorHex,
                    error = entryError,
                    isSaving = isSaving,
                    isLoading = isLoading,
                    isEditMode = entry.id > 0,
                    modifier = modifier,
                    selectedCurrency = selectedCurrency
                )
            }

            // Details Screen Entry
            entry<Routes.SpoolDetails> { entry ->
                LaunchedEffect(entry.id) {
                    spoolDetailsViewModel.loadSpool(entry.id)
                    spoolDetailsViewModel.resetPrintObjectUiState()
                    printHistoryViewModel.triggerId(entry.id)
                }
                LaunchedEffect(spoolDeletionCompleted) { if (spoolDeletionCompleted) safePopBackStack() }
                SpoolDetailsScreen(
                    weightVerificationContent = {
                        com.aadil.spool.ui.screens.details.WeightVerificationCard(spoolDetails, spoolDetailsViewModel)
                    },
                    onWeightCheckStarted = { spoolDetailsViewModel.beginWeightCheck(spoolDetails, "") },
                    onScaleMeasurement = { weight, tare, approximate, dried ->
                        spoolDetailsViewModel.recordScaleWeight(weight, tare, approximate, dried)
                    },
                    spoolDetails = spoolDetails,
                    historyCount = spoolPrintUsageHistoryDetails.count { it.spoolId == entry.id },
                    deletionFailed = spoolDeletionFailed,
                    archiveBusy = archiveBusy,
                    archiveError = archiveError,
                    onArchiveChange = { archived -> spoolDetailsViewModel.setArchived(spoolDetails, archived) },
                    navigateUp = {
                        safePopBackStack()
                    },
                    onUpdateClick = { id ->
                        backStack.add(Routes.SpoolEntry(id = id))
                    },
                    onConfirmDelete = { filament ->
                        spoolDetailsViewModel.deleteSpool(filament)
                    },
                    uiState = printUiState,
                    onPrintWeightValueChange = { newGramsUsed ->
                        spoolDetailsViewModel.quickDeductionUpdateField(
                            gramsUsed = newGramsUsed,
                            printTitle = printUiState.printTitle,
                            isFailed = printUiState.isFailed,
                        )
                    },
                    onPrintTitleValueChange = { newPrintTitle ->
                        spoolDetailsViewModel.quickDeductionUpdateField(
                            gramsUsed = printUiState.gramsUsed,
                            printTitle = newPrintTitle,
                            isFailed = printUiState.isFailed
                        )
                    },
                    onCheckedChange = { newChecked ->
                        spoolDetailsViewModel.quickDeductionUpdateField(
                            gramsUsed = printUiState.gramsUsed,
                            printTitle = printUiState.printTitle,
                            isFailed = newChecked
                        )
                    },
                    onPrintWeightClick = { id, weight ->
                        spoolDetailsViewModel.validateInputErrorsOfPrintObjectUiState()
                        spoolDetailsViewModel.deductCurrentWeight(id, weight)
                    },
                    isPrintErrorState = isPrintErrorState,
                    onPrintHistoryClick = {
                        backStack.add(Routes.PrintHistory(entry.id))
                        printHistoryViewModel.triggerId(entry.id)
                    },
                    onMarkAsDried = { remaining, tare ->
                        spoolDetailsViewModel.markAsDried(entry.id, remaining, tare)
                    },
                    onWeighNow = { remaining, tare ->
                        spoolDetailsViewModel.updateCurrentWeight(entry.id, remaining, tare)
                    }
                )
            }

            entry<Routes.PrintHistory> { entry ->
                PrintHistoryScreen(
                    navigateUp = { safePopBackStack() },
                    usageLog = spoolPrintUsageHistoryDetails,
                    deletionFailed = historyDeletionFailed,
                    onRetryDelete = printHistoryViewModel::retryDelete,
                    onEditClick = { log ->
                        spoolDetailsViewModel.prepareEditLog(log)
                    },
                    onDeleteClick = { usageLog ->
                        printHistoryViewModel.deletePrintItem(usageLog)
                    },
                    uiState = printUiState,
                    onGramsUsedValueChange = { newGramsUsed ->
                        spoolDetailsViewModel.quickDeductionUpdateField(
                            gramsUsed = newGramsUsed,
                            printTitle = printUiState.printTitle,
                            isFailed = printUiState.isFailed,
                        )
                    },
                    onPrintTitleValueChange = { newPrintTitle ->
                        spoolDetailsViewModel.quickDeductionUpdateField(
                            gramsUsed = printUiState.gramsUsed,
                            printTitle = newPrintTitle,
                            isFailed = printUiState.isFailed
                        )
                    },
                    onCheckedChange = { newChecked ->
                        spoolDetailsViewModel.quickDeductionUpdateField(
                            gramsUsed = printUiState.gramsUsed,
                            printTitle = printUiState.printTitle,
                            isFailed = newChecked
                        )
                    },
                    isPrintErrorState = isPrintErrorState,
                    onConfirm = { id, weight ->
                        spoolDetailsViewModel.deductCurrentWeight(id = id, inputWeight = weight)
                    },
                    selectedCurrency = selectedCurrency
                )
            }

            entry<Routes.AnalyticsPrivacy> {
                AnalyticsScreen(navigateUp = safePopBackStack, viewModel = analyticsViewModel)
            }

            entry<Routes.About> {
                AboutScreen(
                    navigateUp = { safePopBackStack() },
                    onOpenSourceLicenseClick = {
                        backStack.add(Routes.OpenSourceLicenses)
                    }
                )
            }

            entry<Routes.OpenSourceLicenses> {
                Scaffold(
                    topBar = {
                        SpoolAppBar(
                            title = stringResource(Res.string.open_source_licenses_label),
                            canNavigateBack = true,
                            navigateUp = safePopBackStack
                        )
                    }
                ) { paddingValues ->
                    LibrariesContainer(
                        aboutLibsJson = aboutLibsJson,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                    )
                }
            }

            entry<Routes.Help> {
                HelpScreen(
                    navigateUp = safePopBackStack
                )
            }

            entry<Routes.FitCheck> { key ->
                val fitCheckViewModel: FitCheckViewModel = koinViewModel()
                val fitCheckState by fitCheckViewModel.uiState.collectAsStateWithLifecycle()
                LaunchedEffect(key.gramsNeeded) { fitCheckViewModel.initialize(key.gramsNeeded) }
                FitCheckScreen(
                    uiState = fitCheckState,
                    onGramsChange = fitCheckViewModel::updateGrams,
                    onReserveChange = fitCheckViewModel::updateReserve,
                    onMaterialChange = fitCheckViewModel::updateMaterial,
                    onColorChange = fitCheckViewModel::updateColor,
                    onAddRoll = { backStack.add(Routes.SpoolEntry(id = 0)) },
                    onCheck = fitCheckViewModel::check,
                    onUseRoll = fitCheckViewModel::useRoll,
                    onPrintTitle = fitCheckViewModel::updatePrintTitle,
                    onSavePrintTitle = fitCheckViewModel::savePrintTitle,
                    onStartPrint = fitCheckViewModel::startPrint,
                    onCancelPrint = fitCheckViewModel::cancelPrint,
                    onBeginOutcome = fitCheckViewModel::beginPrintOutcome,
                    onActualGrams = fitCheckViewModel::updateActualGrams,
                    onSaveOutcome = fitCheckViewModel::savePrintOutcome,
                    onDismissOutcome = fitCheckViewModel::dismissPrintOutcome,
                    onReceiptClick = { receiptId ->
                        fitCheckViewModel.openReceiptRoll(receiptId) { id -> backStack.add(Routes.SpoolDetails(id = id)) }
                    },
                    navigateUp = safePopBackStack,
                    onSpoolClick = { id -> backStack.add(Routes.SpoolDetails(id = id)) }
                )
            }

        }
    )
}
