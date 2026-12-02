package com.rakeshsamant.chatfriends.feature.discover

import com.rakeshsamant.chatfriends.BuildConfig
import com.rakeshsamant.chatfriends.R
import com.rakeshsamant.chatfriends.domain.model.DiscoveryCard
import com.rakeshsamant.chatfriends.domain.model.Intent
import android.Manifest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlin.math.cos
import kotlin.math.sqrt
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun DiscoverScreen(
    modifier: Modifier = Modifier,
    onOpenChat: (chatId: String) -> Unit,
) {
    val viewModel: DiscoverViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()

    val permissions = rememberMultiplePermissionsState(
        // Approximate location is all the app needs (and all it declares in the manifest).
        listOf(Manifest.permission.ACCESS_COARSE_LOCATION),
    )
    val hasLocation = permissions.permissions.any { it.status.isGranted }

    LaunchedEffect(Unit) {
        viewModel.openChat.collect { onOpenChat(it) }
    }
    LaunchedEffect(hasLocation) {
        if (hasLocation) {
            viewModel.onLocationPermissionGranted()
        } else {
            permissions.launchMultiplePermissionRequest()
        }
    }
    Column(modifier.fillMaxSize()) {
        DiscoverHeader(
            state = state,
            onQueryChange = viewModel::onDestinationQueryChange,
            onSearch = viewModel::searchDestination,
            onClearSearch = viewModel::clearDestination,
            onRadius = viewModel::setRadius,
            onFilters = viewModel::openFilters,
            onViewMode = viewModel::setViewMode,
            onShareTravelPlan = viewModel::shareTravelPlanForActiveDestination,
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val cards = state.visibleCards
            when {
                !hasLocation && state.activeDestination == null -> PermissionPrompt(
                    onRequest = { permissions.launchMultiplePermissionRequest() },
                )
                state.loading && cards.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null && cards.isEmpty() -> MessageState(
                    text = state.error.orEmpty(),
                    actionLabel = stringResource(R.string.retry),
                    onAction = { viewModel.refresh(withLocation = true) },
                )
                cards.isEmpty() -> MessageState(
                    text = stringResource(R.string.no_one_around),
                    actionLabel = stringResource(R.string.refresh),
                    onAction = { viewModel.refresh(withLocation = true) },
                )
                state.viewMode == DiscoverViewMode.LIST -> LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(cards, key = { it.userId }) { card ->
                        DiscoveryCardItem(
                            card = card,
                            starting = state.startingConversationWith == card.userId,
                            onStartConversation = { viewModel.startConversation(card.userId) },
                        )
                    }
                }
                else -> DiscoverMap(
                    cards = cards,
                    center = state.location,
                    radiusMeters = state.radiusMeters,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (state.error != null && cards.isNotEmpty()) {
                Text(
                    state.error.orEmpty(),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                )
            }
        }
    }

    if (state.showFilterSheet) {
        FilterSheet(
            initial = state.filters,
            onDismiss = viewModel::closeFilters,
            onApply = viewModel::applyFilters,
        )
    }
}

@Composable
private fun DiscoverHeader(
    state: DiscoverUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClearSearch: () -> Unit,
    onRadius: (Int) -> Unit,
    onFilters: () -> Unit,
    onViewMode: (DiscoverViewMode) -> Unit,
    onShareTravelPlan: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.destinationQuery,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.search_a_destination)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (state.destinationQuery.isNotEmpty()) {
                    IconButton(onClick = onClearSearch) { Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.clear)) }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        )
        if (state.activeDestination != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (state.travelPlanShared) {
                        stringResource(R.string.others_can_find_you, state.activeDestination.orEmpty())
                    } else {
                        stringResource(R.string.traveling_to_share, state.activeDestination.orEmpty())
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!state.travelPlanShared) {
                    Button(onClick = onShareTravelPlan, enabled = !state.sharingTravelPlan) {
                        Text(stringResource(R.string.share))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RadiusChip(state.radiusMeters, onRadius)
            Box(Modifier.weight(1f))
            IconButton(onClick = onFilters) { Icon(Icons.Default.FilterList, contentDescription = stringResource(R.string.filters)) }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            DiscoverViewMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = state.viewMode == mode,
                    onClick = { onViewMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index, DiscoverViewMode.entries.size),
                ) { Text(stringResource(if (mode == DiscoverViewMode.LIST) R.string.view_list else R.string.view_map)) }
            }
        }
    }
}

@Composable
private fun RadiusChip(radiusMeters: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = true,
            onClick = { expanded = true },
            label = { Text(radiusMeters.asDistance()) },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            RadiusOptionsMeters.forEach { r ->
                DropdownMenuItem(
                    text = { Text(r.asDistance()) },
                    onClick = {
                        expanded = false
                        onSelect(r)
                    },
                )
            }
        }
    }
}

private fun Int.asDistance(): String = if (this < 1000) "$this m" else "${this / 1000} km"

@Composable
private fun PermissionPrompt(onRequest: () -> Unit) {
    MessageState(
        text = stringResource(R.string.location_rationale),
        actionLabel = stringResource(R.string.allow_location),
        onAction = onRequest,
    )
}

@Composable
private fun MessageState(text: String, actionLabel: String, onAction: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onAction, modifier = Modifier.padding(top = 16.dp)) { Text(actionLabel) }
    }
}

@Composable
private fun DiscoverMap(
    cards: List<DiscoveryCard>,
    center: LatLon?,
    radiusMeters: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context)
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> mapView.onCreate(null)
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        // The composable enters after the host's ON_CREATE; replay the missed events.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) mapView.onCreate(null)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.setStyle(BuildConfig.MAP_TILE_URL)
            map = m
        }
    }

    LaunchedEffect(map, cards, center) {
        val m = map ?: return@LaunchedEffect
        m.clear()
        val origin = center ?: return@LaunchedEffect
        m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(origin.lat, origin.lon), zoomFor(radiusMeters)))
        cards.forEach { card ->
            val p = approximatePosition(origin, card, radiusMeters)
            m.addMarker(MarkerOptions().position(p).title(card.temporaryAlias).snippet(card.distanceBand))
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private fun zoomFor(radiusMeters: Int): Double = when {
    radiusMeters <= 500 -> 14.5
    radiusMeters <= 1_000 -> 13.5
    radiusMeters <= 3_000 -> 12.0
    radiusMeters <= 5_000 -> 11.3
    radiusMeters <= 10_000 -> 10.3
    else -> 9.0
}

/** Cards carry no coordinates, so scatter them deterministically inside the radius; purely illustrative. */
private fun approximatePosition(origin: LatLon, card: DiscoveryCard, radiusMeters: Int): LatLng {
    val h = card.userId.hashCode()
    val frac = ((h ushr 8) and 0xFFFF) / 65535.0
    val angle = (h and 0xFF) / 255.0 * 2 * Math.PI
    val dist = sqrt(frac) * radiusMeters * 0.9
    val dLat = dist * kotlin.math.sin(angle) / 111_320.0
    val dLon = dist * cos(angle) / (111_320.0 * cos(Math.toRadians(origin.lat)).coerceAtLeast(0.01))
    return LatLng(origin.lat + dLat, origin.lon + dLon)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(
    initial: DiscoverFilters,
    onDismiss: () -> Unit,
    onApply: (DiscoverFilters) -> Unit,
) {
    var interests by remember { mutableStateOf(initial.interests) }
    var interestInput by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(initial.language) }
    var intents by remember { mutableStateOf(initial.intents) }
    var ageRange by remember { mutableStateOf(initial.ageMin.toFloat()..initial.ageMax.toFloat()) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.filters), style = MaterialTheme.typography.titleLarge)

            Text(stringResource(R.string.intent), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Intent.offered.forEach { intent ->
                    FilterChip(
                        selected = intent in intents,
                        onClick = { intents = if (intent in intents) intents - intent else intents + intent },
                        label = { Text(intent.label()) },
                        modifier = Modifier.padding(end = 0.dp),
                    )
                }
            }

            Text(stringResource(R.string.interests), style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = interestInput,
                onValueChange = { interestInput = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.add_an_interest)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    val v = interestInput.trim()
                    if (v.isNotEmpty() && v !in interests) interests = interests + v
                    interestInput = ""
                }),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                interests.forEach { i ->
                    SuggestionChip(onClick = { interests = interests - i }, label = { Text("$i  ×") })
                }
            }

            OutlinedTextField(
                value = language,
                onValueChange = { language = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.languages_comma_separated)) },
            )

            Text(stringResource(R.string.age_range_short, ageRange.start.toInt(), ageRange.endInclusive.toInt()), style = MaterialTheme.typography.titleSmall)
            RangeSlider(
                value = ageRange,
                onValueChange = { ageRange = it },
                valueRange = 18f..99f,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = {
                    interests = emptyList(); language = ""; intents = emptySet(); ageRange = 18f..99f
                }) { Text(stringResource(R.string.reset)) }
                Button(onClick = {
                    onApply(
                        DiscoverFilters(
                            interests = interests,
                            language = language,
                            intents = intents,
                            ageMin = ageRange.start.toInt(),
                            ageMax = ageRange.endInclusive.toInt(),
                        ),
                    )
                }) { Text(stringResource(R.string.apply)) }
            }
        }
    }
}
