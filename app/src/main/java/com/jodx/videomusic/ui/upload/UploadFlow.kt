package com.jodx.videomusic.ui.upload

import com.jodx.videomusic.ui.components.GlassTopScaffold
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jodx.videomusic.data.LocalVideo
import com.jodx.videomusic.data.LocalVideoThumbnail
import com.jodx.videomusic.data.youtube.UploadDraft
import com.jodx.videomusic.data.youtube.UploadVisibility
import com.jodx.videomusic.ui.components.rememberVideoMediaAccessState
import com.jodx.videomusic.ui.home.HomeViewModel
import com.jodx.videomusic.ui.theme.liquidGlass
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where the upload is, as the UI sees it. Held by HomeViewModel so it outlives the screen. */
sealed interface UploadUiState {
    data object Idle : UploadUiState
    data class Uploading(val progress: Float, val title: String) : UploadUiState
    data class Done(val videoId: String) : UploadUiState
    data class Failed(val reason: String) : UploadUiState
}

private enum class CreateTab(val label: String) { VIDEO("Video"), SHORT("Short"), LIVE("Live"), POST("Post") }

/** Shorts are at most three minutes; the picker only offers files that can be one. */
private const val SHORT_MAX_MS = 180_000L

/** What is being uploaded: a gallery file or a fresh recording, as the details pages see it. */
private data class Clip(
    val uri: Uri,
    val durationMs: Long,
    val title: String,
    /** Recorded in-app (so there is a preview step to go back to) rather than picked. */
    val recorded: Boolean,
)

private sealed interface Step {
    /** The tab's own screen: gallery, camera, Live setup or the post composer. */
    data object Main : Step
    /** The gallery picker reached from the Short camera's Add tile. */
    data object ShortGallery : Step
    data class Preview(val clip: Clip) : Step
    data class Details(val clip: Clip) : Step
    data class Visibility(val clip: Clip) : Step
}

/**
 * The create flow, in YouTube's own order: Video | Short | Live | Post tabs.
 *  - Video: pick from the gallery -> Add details -> Set visibility -> upload.
 *  - Short: the camera records (or Add opens the gallery) -> preview -> Add details -> upload.
 *  - Live: camera check, then YouTube's own live setup (see CreateCamera.kt).
 *  - Post: the composer (publishing is not wired, see CreatePost.kt).
 *
 * Only what can really be sent through [HomeViewModel.startUpload] reaches the
 * uploader; the rest is labelled for what it is.
 */
@Composable
fun UploadFlow(
    viewModel: HomeViewModel,
    onClose: () -> Unit,
    onOpenUploaded: (String) -> Unit = {},
) {
    val deviceVideos by viewModel.deviceVideos.collectAsState()
    val ownChannel by viewModel.ownChannel.collectAsState()
    val uploadState by viewModel.uploadState.collectAsState()
    val access = rememberVideoMediaAccessState()
    val context = androidx.compose.ui.platform.LocalContext.current

    var tab by remember { mutableStateOf(CreateTab.VIDEO) }
    var step by remember { mutableStateOf<Step>(Step.Main) }
    var draft by remember { mutableStateOf<UploadDraft?>(null) }
    // The tab row hides while a take is running, as YouTube's does.
    var recording by remember { mutableStateOf(false) }

    LaunchedEffect(access.access) {
        if (access.isReadable) viewModel.loadDeviceVideos()
    }
    LaunchedEffect(Unit) { if (ownChannel == null) viewModel.loadOwnChannel() }
    // Recorded clips live in cache/create. Anything over a day old is a take nobody
    // went on with; clearing on entry keeps the cache from growing without ever
    // touching a clip that is still in this flow.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            File(context.cacheDir, "create").listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
        }
    }

    fun pickedFrom(v: LocalVideo, asShort: Boolean) {
        val clip = Clip(v.uri, v.durationMs, v.title.substringBeforeLast('.'), recorded = false)
        draft = UploadDraft(uri = v.uri, title = clip.title, isShort = asShort)
        step = Step.Details(clip)
    }

    fun backFromDetails(clip: Clip): Step = when {
        clip.recorded -> Step.Preview(clip)
        draft?.isShort == true -> Step.ShortGallery
        else -> Step.Main
    }

    BackHandler {
        when (val s = step) {
            is Step.Visibility -> step = Step.Details(s.clip)
            is Step.Details -> step = backFromDetails(s.clip)
            is Step.Preview, Step.ShortGallery -> step = Step.Main
            Step.Main -> onClose()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        when (val s = step) {
            Step.Main -> Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        CreateTab.VIDEO -> PickPage(
                            shortOnly = false,
                            videos = deviceVideos,
                            needsAccess = !access.isReadable,
                            onRequestAccess = { access.launchRequest() },
                            onClose = onClose,
                            onPick = { pickedFrom(it, asShort = false) },
                        )

                        CreateTab.SHORT -> ShortCameraScreen(
                            onClose = onClose,
                            onOpenGallery = { step = Step.ShortGallery },
                            onRecordingChange = { recording = it },
                            onRecorded = { uri, durationMs ->
                                val clip = Clip(uri, durationMs, title = "", recorded = true)
                                draft = UploadDraft(uri = uri, title = "", isShort = true)
                                step = Step.Preview(clip)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        CreateTab.LIVE -> LiveScreen(
                            channelName = ownChannel?.name.orEmpty(),
                            avatarUrl = ownChannel?.avatarUrl,
                            onClose = onClose,
                            modifier = Modifier.fillMaxSize(),
                        )

                        CreateTab.POST -> PostScreen(
                            channelName = ownChannel?.name.orEmpty(),
                            avatarUrl = ownChannel?.avatarUrl,
                            onClose = onClose,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (!recording) CreateTabs(tab = tab, onTab = { tab = it })
            }

            Step.ShortGallery -> Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                PickPage(
                    shortOnly = true,
                    videos = deviceVideos,
                    needsAccess = !access.isReadable,
                    onRequestAccess = { access.launchRequest() },
                    onClose = { step = Step.Main },
                    onPick = { pickedFrom(it, asShort = true) },
                )
            }

            is Step.Preview -> ClipPreviewPage(
                uri = s.clip.uri,
                onBack = { step = Step.Main },
                onNext = { step = Step.Details(s.clip) },
            )

            is Step.Details -> DetailsPage(
                clip = s.clip,
                draft = draft ?: return@Box,
                channelName = ownChannel?.name.orEmpty(),
                channelHandle = ownChannel?.handle.orEmpty(),
                avatarUrl = ownChannel?.avatarUrl,
                isShort = draft?.isShort == true,
                onChange = { draft = it },
                onBack = { step = backFromDetails(s.clip) },
                onVisibility = { step = Step.Visibility(s.clip) },
                onUpload = {
                    val d = draft
                    if (d != null) {
                        if (viewModel.startUpload(d)) {
                            // Runs in the background from here: the Upload tab of
                            // Downloads (and the top bar icon) show how it goes.
                            android.widget.Toast.makeText(context, "Uploading in the background", android.widget.Toast.LENGTH_SHORT).show()
                            onClose()
                        } else {
                            android.widget.Toast.makeText(context, "Another upload is still running", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )

            is Step.Visibility -> VisibilityPage(
                current = draft?.visibility ?: UploadVisibility.PUBLIC,
                onBack = { step = Step.Details(s.clip) },
                onSelect = { v ->
                    draft = draft?.copy(visibility = v)
                    step = Step.Details(s.clip)
                }
            )
        }

    }
}

/** Video | Short | Live | Post, the same switch YouTube's Create screen has. */
@Composable
private fun CreateTabs(tab: CreateTab, onTab: (CreateTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center
    ) {
        CreateTab.entries.forEach { t ->
            val selected = t == tab
            Text(
                text = t.label,
                color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .then(if (selected) Modifier.liquidGlass(RoundedCornerShape(24.dp), 0.8f) else Modifier)
                    .background(if (selected) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f) else Color.Transparent)
                    .clickable { onTab(t) }
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            )
        }
    }
}

@Composable
private fun PickPage(
    shortOnly: Boolean,
    videos: List<LocalVideo>,
    needsAccess: Boolean,
    onRequestAccess: () -> Unit,
    onClose: () -> Unit,
    onPick: (LocalVideo) -> Unit,
) {
    var albumMenu by remember { mutableStateOf(false) }
    var allAlbums by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf<String?>(null) }

    val folders = remember(videos) { videos.map { it.folderName }.distinct().sorted() }
    val shown = remember(videos, shortOnly, folder) {
        videos.filter { v ->
            (!shortOnly || v.durationMs in 1..SHORT_MAX_MS) &&
                (folder == null || v.folderName == folder)
        }
    }

    // The caller owns the insets (and the tab row under this page).
    Column(Modifier.fillMaxSize()) {
        IconButton(onClick = onClose, modifier = Modifier.padding(start = 8.dp, top = 8.dp).liquidGlass(CircleShape, 0.8f)) {
            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = MaterialTheme.colorScheme.onBackground)
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (shortOnly) "Upload Short from gallery" else "Upload from gallery",
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp)).clickable { albumMenu = true }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (allAlbums) (folder ?: "All albums") else "Videos",
                        color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium
                    )
                    Icon(Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onBackground)
                }
                DropdownMenu(expanded = albumMenu, onDismissRequest = { albumMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Videos") },
                        leadingIcon = { Icon(Icons.Rounded.SmartDisplay, null) },
                        trailingIcon = { if (!allAlbums) Icon(Icons.Rounded.Check, null) },
                        onClick = { allAlbums = false; folder = null; albumMenu = false }
                    )
                    DropdownMenuItem(
                        text = { Text("All albums") },
                        leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, null) },
                        trailingIcon = { if (allAlbums && folder == null) Icon(Icons.Rounded.Check, null) },
                        onClick = { allAlbums = true; folder = null; albumMenu = false }
                    )
                    if (allAlbums) folders.forEach { name ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = { folder = name; albumMenu = false }
                        )
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                needsAccess -> Column(
                    Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Allow access to your videos to upload from your gallery.", color = MaterialTheme.colorScheme.onBackground)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onRequestAccess) { Text("Allow access") }
                }
                shown.isEmpty() -> Text(
                    if (shortOnly) "No videos of 3 minutes or less" else "No videos found",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center)
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(shown, key = { it.id }) { v ->
                        Box(
                            Modifier.aspectRatio(1f).clickable { onPick(v) }
                        ) {
                            AsyncImage(
                                model = LocalVideoThumbnail(v.uri),
                                contentDescription = v.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Text(
                                formatDuration(v.durationMs),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(6.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xB3000000))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailsPage(
    clip: Clip,
    draft: UploadDraft,
    channelName: String,
    channelHandle: String,
    avatarUrl: String?,
    isShort: Boolean,
    onChange: (UploadDraft) -> Unit,
    onBack: () -> Unit,
    onVisibility: () -> Unit,
    onUpload: () -> Unit,
) {
    var showMore by remember { mutableStateOf(false) }
    var thumbMenu by remember { mutableStateOf(false) }
    var framePicker by remember { mutableStateOf(false) }
    val thumbContext = androidx.compose.ui.platform.LocalContext.current
    val thumbScope = androidx.compose.runtime.rememberCoroutineScope()
    val galleryPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { picked ->
        if (picked != null) thumbScope.launch {
            val saved = withContext(Dispatchers.IO) { copyImageAsThumbnail(thumbContext, picked) }
            if (saved != null) onChange(draft.copy(thumbnailUri = saved))
            else android.widget.Toast.makeText(thumbContext, "Could not use that image", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val tagsText = draft.tags.joinToString(", ")
    // YouTube will not publish without the kids answer, so the button waits for it.
    var audienceChosen by remember { mutableStateOf(false) }
    var audienceDialog by remember { mutableStateOf(false) }

    if (thumbMenu) androidx.compose.material3.AlertDialog(
        onDismissRequest = { thumbMenu = false },
        title = { Text("Thumbnail") },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth().clickable {
                        thumbMenu = false
                        galleryPicker.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        )
                    }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, null)
                    Text("Choose from gallery", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    Modifier.fillMaxWidth().clickable { thumbMenu = false; framePicker = true }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.SmartDisplay, null)
                    Text("Pick a frame from the video", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
                }
                if (draft.thumbnailUri != null) Row(
                    Modifier.fillMaxWidth().clickable { thumbMenu = false; onChange(draft.copy(thumbnailUri = null)) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Close, null)
                    Text("Remove custom thumbnail", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.titleMedium)
                }
            }
        },
        confirmButton = { TextButton(onClick = { thumbMenu = false }) { Text("Cancel") } }
    )

    if (framePicker) FramePickerDialog(
        uri = clip.uri,
        durationMs = clip.durationMs,
        onDismiss = { framePicker = false },
        onPicked = { saved -> framePicker = false; onChange(draft.copy(thumbnailUri = saved)) }
    )

    if (audienceDialog) AudienceDialog(
        current = draft.madeForKids,
        onDismiss = { audienceDialog = false },
        onPick = { kids -> onChange(draft.copy(madeForKids = kids)); audienceChosen = true; audienceDialog = false }
    )

    GlassTopScaffold(
        modifier = Modifier.navigationBarsPadding(),
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.liquidGlass(CircleShape, 0.8f)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onBackground)
            }
            Text("Add details", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        }
    ) { glassPadding ->
        Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = glassPadding.calculateTopPadding())) {
            Row(Modifier.padding(16.dp)) {
                Box(Modifier.width(96.dp).height(130.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1A1A1A))) {
                    AsyncImage(
                        model = draft.thumbnailUri ?: LocalVideoThumbnail(clip.uri), contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                    )
                    Text(
                        formatDuration(clip.durationMs), color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    )
                    // The pen: change the thumbnail (gallery or a frame of the video).
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(0xB3000000))
                            .clickable { thumbMenu = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Edit thumbnail", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { onChange(draft.copy(title = it.take(100))) },
                    placeholder = { Text(if (isShort) "Caption your Short" else "Create a title") },
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                    minLines = 3,
                )
            }
            HorizontalLine()
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = avatarUrl, contentDescription = null,
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
                )
                Column(Modifier.padding(start = 12.dp)) {
                    Text(channelName.ifBlank { "Your channel" }, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
                    if (channelHandle.isNotBlank()) Text(channelHandle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            DetailRow(Icons.Rounded.Language, "Visibility", draft.visibility.label(), onVisibility)
            DetailRow(
                Icons.Rounded.Groups, null,
                if (audienceChosen) (if (draft.madeForKids) "Yes, it's made for kids" else "No, it's not made for kids") else "Select audience",
            ) { audienceDialog = true }

            Row(
                Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(28.dp))
                    .liquidGlass(RoundedCornerShape(28.dp), 0.8f).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)).clickable { showMore = !showMore }.padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (showMore) "Show less" else "Show more", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
                Icon(if (showMore) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onBackground)
            }
            if (showMore) {
                OutlinedTextField(
                    value = draft.description,
                    onValueChange = { onChange(draft.copy(description = it.take(5000))) },
                    placeholder = { Text("Add description") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Notes, null) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), minLines = 3,
                )
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { raw ->
                        onChange(draft.copy(tags = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(30)))
                    },
                    placeholder = { Text("Tags, separated by commas") },
                    modifier = Modifier.fillMaxWidth().padding(16.dp), singleLine = true,
                )
                SwitchRow("Allow comments", draft.allowComments) { onChange(draft.copy(allowComments = it)) }
                SwitchRow("Altered or synthetic content (AI)", draft.containsAiContent) { onChange(draft.copy(containsAiContent = it)) }
                SwitchRow("Paid promotion", draft.paidPromotion) { onChange(draft.copy(paidPromotion = it)) }
            }
            Text(
                "Regardless of your location, you're legally required to comply with the " +
                    "Children's Online Privacy Protection Act (COPPA) and/or other laws. " +
                    "You're required to tell us whether your videos are made for kids.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp)
            )
        }
        Button(
            onClick = onUpload,
            enabled = draft.title.isNotBlank() && audienceChosen,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.onBackground,
                contentColor = MaterialTheme.colorScheme.background
            ),
            modifier = Modifier.fillMaxWidth().padding(16.dp).height(56.dp).liquidGlass(RoundedCornerShape(50), 0.8f)
        ) { Text(if (isShort) "Upload Short" else "Upload video", style = MaterialTheme.typography.titleMedium) }
    }
    }
}

@Composable
private fun VisibilityPage(current: UploadVisibility, onBack: () -> Unit, onSelect: (UploadVisibility) -> Unit) {
    GlassTopScaffold(
        modifier = Modifier.navigationBarsPadding(),
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.liquidGlass(CircleShape, 0.8f)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onBackground) }
            Text("Set visibility", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        }
    ) { glassPadding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = glassPadding.calculateTopPadding())) {
        Text("Publish now", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
        listOf(
            Triple(UploadVisibility.PUBLIC, "Public", "Anyone can search for and view"),
            Triple(UploadVisibility.UNLISTED, "Unlisted", "Anyone with the link can view"),
            Triple(UploadVisibility.PRIVATE, "Private", "Only people you choose can view"),
        ).forEach { (v, title, sub) ->
            Row(
                Modifier.fillMaxWidth().clickable { onSelect(v) }.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = v == current, onClick = { onSelect(v) })
                Column(Modifier.padding(start = 8.dp)) {
                    Text(title, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
                    Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    }
}

@Composable
private fun AudienceDialog(current: Boolean, onDismiss: () -> Unit, onPick: (Boolean) -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Audience") },
        text = {
            Column {
                Text("Is this video made for kids?")
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth().clickable { onPick(true) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = current, onClick = { onPick(true) }); Text("Yes, it's made for kids")
                }
                Row(Modifier.fillMaxWidth().clickable { onPick(false) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !current, onClick = { onPick(false) }); Text("No, it's not made for kids")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Writes a thumbnail JPEG (at most 1280 wide, under 2 MB: YouTube's limit) into cache/create. */
private fun writeThumbnail(context: android.content.Context, source: android.graphics.Bitmap): Uri? {
    return try {
        val scaled = if (source.width > 1280) {
            val h = (source.height * 1280f / source.width).toInt().coerceAtLeast(1)
            android.graphics.Bitmap.createScaledBitmap(source, 1280, h, true)
        } else source
        val dir = File(context.cacheDir, "create").apply { mkdirs() }
        val file = File(dir, "thumb_${System.currentTimeMillis()}.jpg")
        var quality = 92
        do {
            file.outputStream().use { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, it) }
            quality -= 10
        } while (file.length() > 2L * 1024 * 1024 && quality > 30)
        Uri.fromFile(file)
    } catch (e: Exception) {
        null
    }
}

/** A picked gallery image, decoded and re-saved as a thumbnail the uploader can read. */
private fun copyImageAsThumbnail(context: android.content.Context, picked: Uri): Uri? {
    return try {
        val bitmap = context.contentResolver.openInputStream(picked)?.use {
            android.graphics.BitmapFactory.decodeStream(it)
        } ?: return null
        writeThumbnail(context, bitmap)
    } catch (e: Exception) {
        null
    }
}

/** Scrub through the video and keep the frame you stop on as the thumbnail. */
@Composable
private fun FramePickerDialog(
    uri: Uri,
    durationMs: Long,
    onDismiss: () -> Unit,
    onPicked: (Uri) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val total = durationMs.coerceAtLeast(1L)
    var position by remember { mutableStateOf(0f) }
    var frame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    val retriever = remember {
        android.media.MediaMetadataRetriever().also {
            try { it.setDataSource(context, uri) } catch (e: Exception) { /* no frames: the preview stays empty */ }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { try { retriever.release() } catch (e: Exception) { } } }

    LaunchedEffect(position) {
        // Debounced so a drag asks for the frame it settles on, not every pixel.
        kotlinx.coroutines.delay(120)
        val bmp = withContext(Dispatchers.IO) {
            try {
                retriever.getFrameAtTime((position * total).toLong() * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST)
            } catch (e: Exception) { null }
        }
        if (bmp != null) frame = bmp
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick a frame") },
        text = {
            Column {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    frame?.let {
                        androidx.compose.foundation.Image(
                            bitmap = it.asImageBitmap(), contentDescription = null,
                            contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                androidx.compose.material3.Slider(value = position, onValueChange = { position = it })
                Text(formatDuration((position * total).toLong()), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                enabled = frame != null && !saving,
                onClick = {
                    val f = frame ?: return@TextButton
                    saving = true
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { writeThumbnail(context, f) }
                        if (saved != null) onPicked(saved) else { saving = false; onDismiss() }
                    }
                }
            ) { Text("Use this frame") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DetailRow(icon: ImageVector, label: String?, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onBackground)
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            if (label != null) Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(value, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun HorizontalLine() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

private fun UploadVisibility.label() = when (this) {
    UploadVisibility.PUBLIC -> "Public"
    UploadVisibility.UNLISTED -> "Unlisted"
    UploadVisibility.PRIVATE -> "Private"
}

private fun formatDuration(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
