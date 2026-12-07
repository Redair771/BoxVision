package com.tushick.boxvision.feature.library

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.tushick.boxvision.R
import com.tushick.boxvision.core.model.BoxVisionProject
import com.tushick.boxvision.core.model.MediaSourceType
import com.tushick.boxvision.core.ui.components.RackCard
import com.tushick.boxvision.core.ui.components.formatDurationMs
import com.tushick.boxvision.core.ui.theme.BoxVisionColors
import com.tushick.boxvision.core.ui.theme.MonoNumericStyle
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
  viewModel: LibraryViewModel,
  onOpenProject: (String) -> Unit,
  onOpenDiagnostics: () -> Unit,
  onOpenGlobalSettings: () -> Unit
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var showCreateSheet by remember { mutableStateOf(false) }
  var renamingProject by remember { mutableStateOf<BoxVisionProject?>(null) }
  var deletingProject by remember { mutableStateOf<BoxVisionProject?>(null) }

  val importJsonLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) viewModel.importProjectFromUri(uri)
  }

  Scaffold(
    containerColor = BoxVisionColors.ObsidianBg,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
          containerColor = BoxVisionColors.ObsidianBg,
          titleContentColor = BoxVisionColors.TextPrimary
        ),
        title = {
          Column {
            Text(
              text = "BoxVision",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold
            )
            Text(
              text = "Hardware Visualizer Studio",
              style = MaterialTheme.typography.labelSmall,
              color = BoxVisionColors.TextSecondary
            )
          }
        },
        actions = {
          IconButton(
            onClick = { importJsonLauncher.launch(arrayOf("application/json", "*/*")) },
            modifier = Modifier.testTag("library_import_json")
          ) {
            Icon(
              imageVector = Icons.Filled.FileOpen,
              contentDescription = "Import project JSON",
              tint = BoxVisionColors.TextSecondary
            )
          }
          IconButton(
            onClick = onOpenDiagnostics,
            modifier = Modifier.testTag("library_diagnostics")
          ) {
            Icon(
              imageVector = Icons.Filled.BugReport,
              contentDescription = "Open diagnostics logs",
              tint = BoxVisionColors.TextSecondary
            )
          }
          IconButton(
            onClick = onOpenGlobalSettings,
            modifier = Modifier.testTag("library_settings")
          ) {
            Icon(
              imageVector = Icons.Filled.Tune,
              contentDescription = "Studio settings",
              tint = BoxVisionColors.TextSecondary
            )
          }
        }
      )
    },
    floatingActionButton = {
      ExtendedFloatingActionButton(
        onClick = { showCreateSheet = true },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = Color(0xFF061018),
        modifier = Modifier.testTag("create_project_fab")
      ) {
        Icon(Icons.Filled.Add, contentDescription = "Create new project")
        Spacer(Modifier.width(8.dp))
        Text("New Project", fontWeight = FontWeight.SemiBold)
      }
    }
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .padding(horizontal = 16.dp)
    ) {
      // Search & sort row
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
      ) {
        OutlinedTextField(
          value = uiState.searchQuery,
          onValueChange = viewModel::setSearchQuery,
          placeholder = { Text("Search decks or tracks", maxLines = 1, overflow = TextOverflow.Ellipsis) },
          leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
          trailingIcon = {
            if (uiState.searchQuery.isNotEmpty()) {
              IconButton(onClick = { viewModel.setSearchQuery("") }) {
                Icon(Icons.Filled.Clear, contentDescription = "Clear search")
              }
            }
          },
          singleLine = true,
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier
            .weight(1f)
            .testTag("library_search_input")
        )
        FilterChip(
          selected = uiState.sortMode == ProjectSortMode.NAME,
          onClick = {
            val next = if (uiState.sortMode == ProjectSortMode.RECENT) ProjectSortMode.NAME else ProjectSortMode.RECENT
            viewModel.setSortMode(next)
          },
          label = { Text(uiState.sortMode.label, maxLines = 1) },
          leadingIcon = {
            Icon(Icons.Filled.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
          },
          modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("library_sort_chip")
        )
      }

      if (uiState.loadIssues.isNotEmpty()) {
        RackCard(
          borderColor = BoxVisionColors.WarningAmber.copy(alpha = 0.6f),
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                "${uiState.loadIssues.size} unreadable project file(s) skipped",
                style = MaterialTheme.typography.titleSmall,
                color = BoxVisionColors.WarningAmber
              )
              Text(
                "Restore the demo studio deck or re-import a backup JSON.",
                style = MaterialTheme.typography.bodySmall,
                color = BoxVisionColors.TextSecondary
              )
            }
            TextButton(onClick = viewModel::restoreDemoProject) {
              Text("Restore Demo")
            }
          }
        }
      }

      if (uiState.isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          CircularProgressIndicator()
        }
      } else if (uiState.filteredProjects.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
          RackCard(modifier = Modifier.fillMaxWidth()) {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              modifier = Modifier.fillMaxWidth()
            ) {
              Icon(
                Icons.Filled.Radio,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp)
              )
              Spacer(Modifier.height(10.dp))
              Text("No projects match", style = MaterialTheme.typography.titleMedium)
              Spacer(Modifier.height(4.dp))
              Text(
                "Create a new hardware visualizer or restore the bundled studio demo.",
                style = MaterialTheme.typography.bodySmall,
                color = BoxVisionColors.TextSecondary
              )
              Spacer(Modifier.height(14.dp))
              Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                  onClick = viewModel::restoreDemoProject,
                  modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text("Restore Demo") }
                Button(
                  onClick = { showCreateSheet = true },
                  modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) { Text("New Project") }
              }
            }
          }
        }
      } else {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          contentPadding = PaddingValues(bottom = 96.dp)
        ) {
          items(uiState.filteredProjects, key = { it.id }) { project ->
            ProjectLibraryCard(
              project = project,
              onOpen = { onOpenProject(project.id) },
              onRename = { renamingProject = project },
              onDuplicate = { viewModel.duplicateProject(project.id) },
              onExportJson = {
                scope.launch {
                  runCatching {
                    val uri = viewModel.projectRepo.exportProjectFileUri(project)
                    val share = Intent(Intent.ACTION_SEND).apply {
                      type = "application/json"
                      putExtra(Intent.EXTRA_STREAM, uri)
                      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(share, "Share BoxVision Project JSON"))
                  }.onFailure { err ->
                    viewModel.reportError("Unable to export project: ${err.message ?: "No share app available"}")
                  }
                }
              },
              onDelete = { deletingProject = project }
            )
          }
        }
      }
    }
  }

  uiState.errorMessage?.let { msg ->
    AlertDialog(
      onDismissRequest = viewModel::dismissError,
      title = { Text("Project Notice") },
      text = { Text(msg) },
      confirmButton = {
        TextButton(onClick = viewModel::dismissError) { Text("OK") }
      }
    )
  }

  if (showCreateSheet) {
    CreateProjectSheet(
      isBusy = uiState.isCreatingProject,
      onDismiss = { showCreateSheet = false },
      onCreate = { name, imgUri, audioUri, useDemo ->
        viewModel.createProject(name, imgUri, audioUri, useDemo) { createdId ->
          showCreateSheet = false
          onOpenProject(createdId)
        }
      }
    )
  }

  renamingProject?.let { target ->
    var nameInput by remember(target.id) { mutableStateOf(target.name) }
    val trimmed = nameInput.trim()
    val isInvalid = trimmed.isEmpty()
    AlertDialog(
      onDismissRequest = { renamingProject = null },
      title = { Text("Rename Project") },
      text = {
        OutlinedTextField(
          value = nameInput,
          onValueChange = { nameInput = it.take(60) },
          singleLine = true,
          isError = isInvalid,
          label = { Text("Project name") },
          supportingText = if (isInvalid) {
            { Text("Project name cannot be empty") }
          } else null
        )
      },
      confirmButton = {
        Button(
          enabled = !isInvalid,
          onClick = {
            viewModel.renameProject(target.id, trimmed)
            renamingProject = null
          },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Save") }
      },
      dismissButton = {
        TextButton(
          onClick = { renamingProject = null },
          modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) { Text("Cancel") }
      }
    )
  }

  deletingProject?.let { target ->
    AlertDialog(
      onDismissRequest = { deletingProject = null },
      title = { Text("Delete \"${target.name}\"?") },
      text = { Text("This deletes the local project configuration. Your original device media stays untouched.") },
      confirmButton = {
        Button(
          colors = ButtonDefaults.buttonColors(containerColor = BoxVisionColors.ErrorCrimson),
          onClick = {
            viewModel.deleteProject(target.id)
            deletingProject = null
          }
        ) { Text("Delete") }
      },
      dismissButton = {
        TextButton(onClick = { deletingProject = null }) { Text("Cancel") }
      }
    )
  }
}

@Composable
private fun ProjectLibraryCard(
  project: BoxVisionProject,
  onOpen: () -> Unit,
  onRename: () -> Unit,
  onDuplicate: () -> Unit,
  onExportJson: () -> Unit,
  onDelete: () -> Unit
) {
  var menuExpanded by remember { mutableStateOf(false) }
  val editedLabel = remember(project.updatedAt) {
    SimpleDateFormat("MMM d · HH:mm", Locale.US).format(Date(project.updatedAt))
  }
  val hasAudio = project.audioSourceType != MediaSourceType.MISSING
  val imgMissing = project.imageSourceType == MediaSourceType.FILE_PATH && !File(project.imagePathOrUri).exists()

  Surface(
    shape = RoundedCornerShape(16.dp),
    color = BoxVisionColors.SlateSurface,
    border = BorderStroke(1.dp, BoxVisionColors.HairlineBorder),
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onOpen)
      .testTag("project_card_${project.id}")
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      Box(
        modifier = Modifier
          .size(width = 82.dp, height = 96.dp)
          .clip(RoundedCornerShape(12.dp))
          .background(BoxVisionColors.ObsidianBg),
        contentAlignment = Alignment.Center
      ) {
        when {
          project.imageSourceType == MediaSourceType.DEMO_RESOURCE -> {
            Image(
              painter = painterResource(R.drawable.img_demo_boombox_1796527356417),
              contentDescription = "${project.name} hardware photo",
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize()
            )
          }
          !imgMissing && project.imageSourceType == MediaSourceType.FILE_PATH -> {
            AsyncImage(
              model = File(project.imagePathOrUri),
              contentDescription = "${project.name} hardware photo",
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize()
            )
          }
          else -> {
            Icon(
              Icons.Filled.BrokenImage,
              contentDescription = "Missing hardware photo",
              tint = BoxVisionColors.WarningAmber
            )
          }
        }
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(
              Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)))
            )
        )
        Text(
          text = "${project.calibration.pins.size} pins",
          style = MonoNumericStyle,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(6.dp)
        )
      }

      Column(modifier = Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = project.name,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
          )
          if (project.isDemo) {
            Surface(
              shape = RoundedCornerShape(6.dp),
              color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            ) {
              Text(
                "DEMO",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
              )
            }
          }
        }
        Spacer(Modifier.height(4.dp))
        Text(
          text = if (hasAudio) {
            "${project.audioMetadata.title} · ${formatDurationMs(project.effectiveDurationMs())}"
          } else {
            "No audio track attached"
          },
          style = MaterialTheme.typography.bodySmall,
          color = if (hasAudio) BoxVisionColors.TextSecondary else BoxVisionColors.WarningAmber,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = "${project.calibration.deviceProfile.displayName} · $editedLabel",
          style = MaterialTheme.typography.labelSmall,
          color = BoxVisionColors.TextMuted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }

      Box {
        IconButton(
          onClick = { menuExpanded = true },
          modifier = Modifier.testTag("project_menu_${project.id}")
        ) {
          Icon(
            Icons.Filled.MoreVert,
            contentDescription = "Project actions",
            tint = BoxVisionColors.TextSecondary
          )
        }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
          DropdownMenuItem(
            text = { Text("Rename") },
            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
            onClick = { menuExpanded = false; onRename() }
          )
          DropdownMenuItem(
            text = { Text("Duplicate") },
            leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
            onClick = { menuExpanded = false; onDuplicate() }
          )
          DropdownMenuItem(
            text = { Text("Export JSON") },
            leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
            onClick = { menuExpanded = false; onExportJson() }
          )
          DropdownMenuItem(
            text = { Text("Delete", color = BoxVisionColors.ErrorCrimson) },
            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = BoxVisionColors.ErrorCrimson) },
            onClick = { menuExpanded = false; onDelete() }
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateProjectSheet(
  isBusy: Boolean,
  onDismiss: () -> Unit,
  onCreate: (name: String, imageUri: Uri?, audioUri: Uri?, useDemoStarter: Boolean) -> Unit
) {
  var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
  var selectedAudioUri by remember { mutableStateOf<Uri?>(null) }
  var useDemoStarter by remember { mutableStateOf(false) }
  var projectName by remember { mutableStateOf("") }

  val photoPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia()
  ) { uri ->
    if (uri != null) {
      selectedImageUri = uri
      useDemoStarter = false
      if (projectName.isBlank()) projectName = "Custom Hardware Deck"
    }
  }

  val audioPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) selectedAudioUri = uri
  }

  BackHandler(enabled = isBusy) {}
  val sheetState = rememberModalBottomSheetState(
    skipPartiallyExpanded = true,
    confirmValueChange = { next -> !isBusy || next != SheetValue.Hidden }
  )

  ModalBottomSheet(
    onDismissRequest = { if (!isBusy) onDismiss() },
    sheetState = sheetState,
    containerColor = BoxVisionColors.SlateSurface
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .padding(horizontal = 20.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      Text("New BoxVision Project", style = MaterialTheme.typography.titleLarge)
      Text(
        "Step 1: Choose a hardware photo (or load the bundled demo deck). Step 2: Optional audio track. Step 3: Name & open.",
        style = MaterialTheme.typography.bodySmall,
        color = BoxVisionColors.TextSecondary
      )

      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
          onClick = {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
          },
          enabled = !isBusy,
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 48.dp)
            .testTag("create_pick_photo")
        ) {
          Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(if (selectedImageUri != null) "Photo Ready" else "Pick Photo", maxLines = 1)
        }
        OutlinedButton(
          onClick = {
            useDemoStarter = true
            selectedImageUri = null
            if (projectName.isBlank()) projectName = "Retro Boombox Copy"
          },
          enabled = !isBusy,
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 48.dp)
            .testTag("create_use_demo")
        ) {
          Icon(Icons.Filled.Radio, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(6.dp))
          Text(if (useDemoStarter) "Demo Selected" else "Demo Deck", maxLines = 1)
        }
      }

      OutlinedButton(
        onClick = { audioPicker.launch(arrayOf("audio/*")) },
        enabled = !isBusy && !useDemoStarter,
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 48.dp)
          .testTag("create_pick_audio")
      ) {
        Icon(Icons.Filled.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
          when {
            useDemoStarter -> "Bundled Demo Groove Included"
            selectedAudioUri != null -> "Audio Track Selected"
            else -> "Step 2: Attach Audio Track (Optional)"
          }
        )
      }

      OutlinedTextField(
        value = projectName,
        onValueChange = { projectName = it.take(60) },
        enabled = !isBusy,
        label = { Text("Step 3: Project Name") },
        placeholder = { Text("My Boombox Studio") },
        singleLine = true,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("create_project_name_input")
      )

      Button(
        onClick = {
          onCreate(projectName, selectedImageUri, selectedAudioUri, useDemoStarter)
        },
        enabled = !isBusy && (selectedImageUri != null || useDemoStarter),
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 52.dp)
          .testTag("create_project_confirm")
      ) {
        if (isBusy) {
          CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
          Text("Create & Open Studio", fontWeight = FontWeight.SemiBold)
        }
      }
      Spacer(Modifier.height(12.dp))
    }
  }
}
