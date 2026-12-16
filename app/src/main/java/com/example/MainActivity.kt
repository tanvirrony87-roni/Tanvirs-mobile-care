package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.AiDoctorRepository
import com.example.ai.WavAudioPlayer
import com.example.data.MobileCareRepository
import com.example.data.PreferencesStore
import com.example.firebase.authStateFlow
import com.example.firebase.configureAppCheck
import com.example.i18n.AppStrings
import com.example.ui.screens.AiDoctorScreen
import com.example.ui.screens.AppSectionRoute
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.BatteryPerformanceScreen
import com.example.ui.screens.CacheCleanerScreen
import com.example.ui.screens.CameraDiagnosticScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DeviceDiagnosticScreen
import com.example.ui.screens.DiagnosticReportsScreen
import com.example.ui.screens.DuplicateFinderScreen
import com.example.ui.screens.NetworkDiagnosticScreen
import com.example.ui.screens.QuickFixCenterScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StorageCleanerScreen
import com.example.ui.theme.BgDeep
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.MobileCareTheme
import com.example.ui.theme.SurfaceDark
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Step 1: Configure App Check with launch intent before setContent / ViewModels / Firebase
        configureAppCheck(this, intent)
        enableEdgeToEdge()

        setContent {
            MobileCareTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = BgDeep) {
                    AppNavigation()
                }
            }
        }
    }
}

@Composable
fun AppNavigation(auth: FirebaseAuth = Firebase.auth) {
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            MobileCareShell(currentUserId = user.uid)
        }
    }
}

private data class NavSectionItem(
    val route: AppSectionRoute,
    val label: String,
    val icon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileCareShell(currentUserId: String) {
    val vm: MobileCareViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val dbId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(dbId)
                MobileCareViewModel(
                    appContext = app.applicationContext,
                    repository = MobileCareRepository(db),
                    preferencesStore = PreferencesStore(app.applicationContext),
                    aiRepository = AiDoctorRepository(),
                    wavPlayer = WavAudioPlayer(app.applicationContext),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val lang by vm.language.collectAsStateWithLifecycle()
    val strings = AppStrings.get(lang)
    val banner by vm.statusBanner.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(banner) {
        if (!banner.isNullOrBlank()) {
            snackbarHostState.showSnackbar(banner!!)
            vm.clearBanner()
        }
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AppSectionRoute.DASHBOARD.routeKey
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val allSections = listOf(
        NavSectionItem(AppSectionRoute.DASHBOARD, strings.dashboard, Icons.Default.Dashboard),
        NavSectionItem(AppSectionRoute.NETWORK, strings.networkDiagnosis, Icons.Default.NetworkCheck),
        NavSectionItem(AppSectionRoute.CAMERA, strings.cameraDiagnosis, Icons.Default.PhotoCamera),
        NavSectionItem(AppSectionRoute.DEVICE, strings.deviceDiagnosis, Icons.Default.Devices),
        NavSectionItem(AppSectionRoute.STORAGE, strings.storageCleaner, Icons.Default.DeleteSweep),
        NavSectionItem(AppSectionRoute.DUPLICATES, strings.duplicateFinder, Icons.Default.ContentCopy),
        NavSectionItem(AppSectionRoute.CACHE, strings.cacheCleaner, Icons.Default.CleaningServices),
        NavSectionItem(AppSectionRoute.BATTERY, strings.batteryPerformance, Icons.Default.BatteryChargingFull),
        NavSectionItem(AppSectionRoute.QUICK_FIX, strings.quickFixCenter, Icons.Default.Build),
        NavSectionItem(AppSectionRoute.REPORTS, strings.diagnosticReports, Icons.Default.Assessment),
        NavSectionItem(AppSectionRoute.SETTINGS, strings.settings, Icons.Default.Settings),
        NavSectionItem(AppSectionRoute.AI_DOCTOR, strings.aiDoctor, Icons.Default.Psychology)
    )

    val quickBarItems = listOf(
        NavSectionItem(AppSectionRoute.DASHBOARD, strings.dashboard, Icons.Default.Dashboard),
        NavSectionItem(AppSectionRoute.CAMERA, strings.cameraDiagnosis, Icons.Default.PhotoCamera),
        NavSectionItem(AppSectionRoute.NETWORK, strings.networkDiagnosis, Icons.Default.NetworkCheck),
        NavSectionItem(AppSectionRoute.STORAGE, strings.storageCleaner, Icons.Default.DeleteSweep),
        NavSectionItem(AppSectionRoute.AI_DOCTOR, strings.aiDoctor, Icons.Default.Psychology)
    )

    fun navigateTo(route: AppSectionRoute) {
        navController.navigate(route.routeKey) {
            launchSingleTop = true
            restoreState = true
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = SurfaceDark) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp)
                ) {
                    Text(
                        text = strings.appTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                    Text(
                        text = strings.appSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = CyanAccent,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    allSections.forEach { item ->
                        NavigationDrawerItem(
                            icon = { Icon(item.icon, contentDescription = item.label) },
                            label = { Text(item.label) },
                            selected = currentRoute == item.route.routeKey,
                            onClick = {
                                scope.launch { drawerState.close() }
                                navigateTo(item.route)
                            },
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 2.dp)
                                .testTag("drawer_${item.route.routeKey}")
                        )
                    }
                }
            }
        }
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 700.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        title = {
                            val title = allSections.firstOrNull { it.route.routeKey == currentRoute }?.label
                                ?: strings.appTitle
                            Text(title, maxLines = 1)
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.testTag("open_nav_drawer_btn")
                            ) {
                                Icon(Icons.Default.Menu, contentDescription = "Menu")
                            }
                        },
                        actions = {
                            IconButton(
                                onClick = { navigateTo(AppSectionRoute.AI_DOCTOR) },
                                modifier = Modifier.testTag("top_ai_doctor_btn")
                            ) {
                                Icon(Icons.Default.Psychology, contentDescription = strings.aiDoctor, tint = CyanAccent)
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(containerColor = SurfaceDark) {
                            quickBarItems.forEach { item ->
                                NavigationBarItem(
                                    selected = currentRoute == item.route.routeKey,
                                    onClick = { navigateTo(item.route) },
                                    icon = { Icon(item.icon, contentDescription = item.label) },
                                    label = { Text(item.label, maxLines = 1) },
                                    modifier = Modifier.testTag("bottom_${item.route.routeKey}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(containerColor = SurfaceDark) {
                            quickBarItems.forEach { item ->
                                NavigationRailItem(
                                    selected = currentRoute == item.route.routeKey,
                                    onClick = { navigateTo(item.route) },
                                    icon = { Icon(item.icon, contentDescription = item.label) },
                                    label = { Text(item.label, maxLines = 1) }
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        NavHost(
                            navController = navController,
                            startDestination = AppSectionRoute.DASHBOARD.routeKey
                        ) {
                            composable(AppSectionRoute.DASHBOARD.routeKey) {
                                DashboardScreen(vm = vm, onNavigate = ::navigateTo)
                            }
                            composable(AppSectionRoute.NETWORK.routeKey) {
                                NetworkDiagnosticScreen(vm = vm)
                            }
                            composable(AppSectionRoute.CAMERA.routeKey) {
                                CameraDiagnosticScreen(vm = vm)
                            }
                            composable(AppSectionRoute.DEVICE.routeKey) {
                                DeviceDiagnosticScreen(
                                    vm = vm,
                                    onNavigateToReports = { navigateTo(AppSectionRoute.REPORTS) }
                                )
                            }
                            composable(AppSectionRoute.STORAGE.routeKey) {
                                StorageCleanerScreen(vm = vm)
                            }
                            composable(AppSectionRoute.DUPLICATES.routeKey) {
                                DuplicateFinderScreen(vm = vm)
                            }
                            composable(AppSectionRoute.CACHE.routeKey) {
                                CacheCleanerScreen(vm = vm)
                            }
                            composable(AppSectionRoute.BATTERY.routeKey) {
                                BatteryPerformanceScreen(vm = vm)
                            }
                            composable(AppSectionRoute.QUICK_FIX.routeKey) {
                                QuickFixCenterScreen(vm = vm)
                            }
                            composable(AppSectionRoute.REPORTS.routeKey) {
                                DiagnosticReportsScreen(vm = vm)
                            }
                            composable(AppSectionRoute.SETTINGS.routeKey) {
                                SettingsScreen(vm = vm)
                            }
                            composable(AppSectionRoute.AI_DOCTOR.routeKey) {
                                AiDoctorScreen(vm = vm)
                            }
                        }
                    }
                }
            }
        }
    }
}
