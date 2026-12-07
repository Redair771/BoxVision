package com.tushick.boxvision.app

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.tushick.boxvision.core.ui.components.StudioDestination
import com.tushick.boxvision.core.ui.theme.BoxVisionTheme
import com.tushick.boxvision.feature.audio.AudioWorkspaceScreen
import com.tushick.boxvision.feature.export.ExportWorkspaceScreen
import com.tushick.boxvision.feature.library.LibraryScreen
import com.tushick.boxvision.feature.library.LibraryViewModel
import com.tushick.boxvision.feature.mapping.MappingWorkspaceScreen
import com.tushick.boxvision.feature.studio.DiagnosticsLogsDialog
import com.tushick.boxvision.feature.studio.StudioOverviewScreen
import com.tushick.boxvision.feature.studio.StudioSettingsDialog
import com.tushick.boxvision.feature.studio.StudioViewModel
import com.tushick.boxvision.feature.visuals.VisualLabScreen

object BoxVisionRoutes {
  const val LIBRARY = "library"
  const val STUDIO = "studio/{projectId}"
  const val MAP = "map/{projectId}"
  const val VISUALS = "visuals/{projectId}"
  const val AUDIO = "audio/{projectId}"
  const val EXPORT = "export/{projectId}"

  fun studio(projectId: String) = "studio/$projectId"
  fun map(projectId: String) = "map/$projectId"
  fun visuals(projectId: String) = "visuals/$projectId"
  fun audio(projectId: String) = "audio/$projectId"
  fun export(projectId: String) = "export/$projectId"
}

@Composable
fun BoxVisionAppRoot() {
  val navController = rememberNavController()
  val libraryViewModel: LibraryViewModel = viewModel()
  val studioViewModel: StudioViewModel = viewModel()

  val libraryUi by libraryViewModel.uiState.collectAsStateWithLifecycle()
  var showGlobalSettings by remember { mutableStateOf(false) }
  var showDiagnostics by remember { mutableStateOf(false) }

  fun navigateStudioTab(projectId: String, dest: StudioDestination) {
    val route = when (dest) {
      StudioDestination.MAP -> BoxVisionRoutes.map(projectId)
      StudioDestination.VISUALS -> BoxVisionRoutes.visuals(projectId)
      StudioDestination.AUDIO -> BoxVisionRoutes.audio(projectId)
      StudioDestination.EXPORT -> BoxVisionRoutes.export(projectId)
    }
    navController.navigate(route) {
      popUpTo(BoxVisionRoutes.studio(projectId)) {
        inclusive = false
        saveState = true
      }
      launchSingleTop = true
      restoreState = true
    }
  }

  BoxVisionTheme(accentPreset = libraryUi.preferences.accentPreset) {
    NavHost(
      navController = navController,
      startDestination = BoxVisionRoutes.LIBRARY
    ) {
      composable(BoxVisionRoutes.LIBRARY) {
        LibraryScreen(
          viewModel = libraryViewModel,
          onOpenProject = { projectId ->
            studioViewModel.openProject(projectId)
            navController.navigate(BoxVisionRoutes.studio(projectId))
          },
          onOpenDiagnostics = { showDiagnostics = true },
          onOpenGlobalSettings = { showGlobalSettings = true }
        )
      }

      composable(
        route = BoxVisionRoutes.STUDIO,
        arguments = listOf(navArgument("projectId") { type = NavType.StringType })
      ) { entry ->
        val projectId = entry.arguments?.getString("projectId") ?: return@composable
        LaunchedEffect(projectId) { studioViewModel.openProject(projectId) }
        StudioOverviewScreen(
          viewModel = studioViewModel,
          onBackToLibrary = {
            studioViewModel.flushAndPauseOnExit()
            navController.popBackStack(BoxVisionRoutes.LIBRARY, inclusive = false)
          },
          onNavigateDestination = { dest -> navigateStudioTab(projectId, dest) },
          onOpenSettings = { showGlobalSettings = true },
          onOpenDiagnostics = { showDiagnostics = true }
        )
      }

      composable(
        route = BoxVisionRoutes.MAP,
        arguments = listOf(navArgument("projectId") { type = NavType.StringType })
      ) { entry ->
        val projectId = entry.arguments?.getString("projectId") ?: return@composable
        LaunchedEffect(projectId) { studioViewModel.openProject(projectId) }
        MappingWorkspaceScreen(
          viewModel = studioViewModel,
          onBack = { navController.popBackStack() },
          onNavigateDestination = { dest -> navigateStudioTab(projectId, dest) }
        )
      }

      composable(
        route = BoxVisionRoutes.VISUALS,
        arguments = listOf(navArgument("projectId") { type = NavType.StringType })
      ) { entry ->
        val projectId = entry.arguments?.getString("projectId") ?: return@composable
        LaunchedEffect(projectId) { studioViewModel.openProject(projectId) }
        VisualLabScreen(
          viewModel = studioViewModel,
          onBack = { navController.popBackStack() },
          onNavigateDestination = { dest -> navigateStudioTab(projectId, dest) }
        )
      }

      composable(
        route = BoxVisionRoutes.AUDIO,
        arguments = listOf(navArgument("projectId") { type = NavType.StringType })
      ) { entry ->
        val projectId = entry.arguments?.getString("projectId") ?: return@composable
        LaunchedEffect(projectId) { studioViewModel.openProject(projectId) }
        AudioWorkspaceScreen(
          viewModel = studioViewModel,
          onBack = { navController.popBackStack() },
          onNavigateDestination = { dest -> navigateStudioTab(projectId, dest) }
        )
      }

      composable(
        route = BoxVisionRoutes.EXPORT,
        arguments = listOf(navArgument("projectId") { type = NavType.StringType })
      ) { entry ->
        val projectId = entry.arguments?.getString("projectId") ?: return@composable
        LaunchedEffect(projectId) { studioViewModel.openProject(projectId) }
        ExportWorkspaceScreen(
          viewModel = studioViewModel,
          onBack = { navController.popBackStack() },
          onNavigateDestination = { dest -> navigateStudioTab(projectId, dest) }
        )
      }
    }

    if (showGlobalSettings) {
      StudioSettingsDialog(
        preferences = libraryUi.preferences,
        onSetAccent = { studioViewModel.setPreferences(accent = it) },
        onSetReducedMotion = { studioViewModel.setPreferences(reducedMotion = it) },
        onSetLoupeEnabled = { studioViewModel.setPreferences(loupeEnabled = it) },
        onSetSnapStrength = { studioViewModel.setPreferences(snapStrength = it) },
        onSetGridGuides = { studioViewModel.setPreferences(gridGuides = it) },
        onSetOneHandedMode = { studioViewModel.setPreferences(oneHandedMode = it) },
        onDismiss = { showGlobalSettings = false }
      )
    }

    if (showDiagnostics) {
      DiagnosticsLogsDialog(onDismiss = { showDiagnostics = false })
    }
  }
}
