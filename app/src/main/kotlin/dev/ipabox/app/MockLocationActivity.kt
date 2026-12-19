// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.ipabox.app.ui.theme.IpaBoxTheme
import dev.ipabox.app.ui.theme.IpaBoxThemeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

class MockLocationActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            IpaBoxTheme {
                MockLocationScreen(onBack = { finish() })
            }
        }
    }
}

private data class GeoSearchHit(
    val name: String,
    val detail: String,
    val lat: Double,
    val lng: Double,
)

private suspend fun searchPlacesOnlineAndLocal(
    context: Context,
    query: String,
    localFavorites: List<MockLocationStore.SavedPlace>,
): List<GeoSearchHit> = withContext(Dispatchers.IO) {
    val q = query.trim()
    if (q.isEmpty()) return@withContext emptyList()
    val results = mutableListOf<GeoSearchHit>()
    for (fav in localFavorites) {
        if (fav.name.contains(q, ignoreCase = true)) {
            results += GeoSearchHit(
                name = fav.name,
                detail = String.format(Locale.US, "%.4f, %.4f", fav.lat, fav.lng),
                lat = fav.lat,
                lng = fav.lng,
            )
        }
    }
    try {
        val url = "https://nominatim.openstreetmap.org/search?format=json&limit=6&q=" +
            URLEncoder.encode(q, "UTF-8")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("User-Agent", "IpaBox/1.0")
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode in 200..299) {
                val raw = BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use {
                    it.readText()
                }
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val lat = o.optString("lat").toDoubleOrNull() ?: continue
                    val lng = o.optString("lon").toDoubleOrNull() ?: continue
                    val display = o.optString("display_name", "").trim()
                    if (display.isEmpty()) continue
                    val parts = display.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    val shortName = parts.firstOrNull() ?: display
                    results += GeoSearchHit(shortName, display, lat, lng)
                }
            }
        } finally {
            conn.disconnect()
        }
    } catch (_: Exception) {
    }
    results
}

private class MapBridge(
    private val activity: ComponentActivity,
    private val onPicked: (Double, Double) -> Unit,
) {
    @JavascriptInterface
    fun onMapPicked(lat: Double, lng: Double) {
        activity.runOnUiThread {
            onPicked(lat, lng)
        }
    }
}

private fun formatCoord(v: Double): String = String.format(Locale.US, "%.6f", v)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MockLocationScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()

    var enabled by remember { mutableStateOf(MockLocationStore.isEnabled(appContext)) }
    var jitter by remember { mutableStateOf(MockLocationStore.isJitterEnabled(appContext)) }
    var mapProvider by remember { mutableIntStateOf(MockLocationStore.getMapProvider(appContext)) }
    var activeLat by remember { mutableDoubleStateOf(MockLocationStore.getLatitude(appContext)) }
    var activeLng by remember { mutableDoubleStateOf(MockLocationStore.getLongitude(appContext)) }
    var activeLabel by remember { mutableStateOf(MockLocationStore.getLabel(appContext)) }
    var latInput by remember { mutableStateOf(formatCoord(activeLat)) }
    var lngInput by remember { mutableStateOf(formatCoord(activeLng)) }

    var searchQuery by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<GeoSearchHit>>(emptyList()) }
    var favorites by remember { mutableStateOf(MockLocationStore.getFavorites(appContext)) }
    var showAddFavDialog by remember { mutableStateOf(false) }
    var favNameInput by remember { mutableStateOf("") }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var mapReady by remember { mutableStateOf(false) }

    val applyLocation: (Double, Double, String, Boolean) -> Unit = { lat, lng, label, panMap ->
        val cLat = MockLocationStore.clampLat(lat)
        val cLng = MockLocationStore.clampLng(lng)
        activeLat = cLat
        activeLng = cLng
        activeLabel = label
        latInput = formatCoord(cLat)
        lngInput = formatCoord(cLng)
        MockLocationStore.setLocation(appContext, cLat, cLng, 35f, label)
        if (enabled) {
            LocationLink.refresh(appContext)
        }
        if (panMap && mapReady) {
            webViewRef?.evaluateJavascript("window.setPin($cLat, $cLng);", null)
        }
    }

    val runSearch: () -> Unit = {
        val q = searchQuery.trim()
        if (q.isNotEmpty() && !searching) {
            searching = true
            scope.launch {
                val hits = searchPlacesOnlineAndLocal(appContext, q, favorites)
                searching = false
                searchResults = hits
                if (hits.isEmpty()) {
                    Toast.makeText(context, R.string.mock_loc_search_empty, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Text(
                        text = stringResource(R.string.mock_loc_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Surface(
                            shape = androidx.compose.foundation.shape.CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(38.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = stringResource(R.string.back),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                },
                actions = {
                    Surface(
                        color = if (enabled) {
                            IpaBoxThemeTokens.status.ok.copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (enabled) R.string.mock_loc_badge_on else R.string.mock_loc_badge_off,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (enabled) {
                                IpaBoxThemeTokens.status.ok
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val next = !enabled
                                enabled = next
                                MockLocationStore.setEnabled(appContext, next)
                                LocationLink.refresh(appContext)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.mock_loc_enable),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = stringResource(R.string.mock_loc_enable_detail),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { on ->
                                enabled = on
                                MockLocationStore.setEnabled(appContext, on)
                                LocationLink.refresh(appContext)
                            },
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val next = !jitter
                                jitter = next
                                MockLocationStore.setJitterEnabled(appContext, next)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.mock_loc_jitter),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = stringResource(R.string.mock_loc_jitter_detail),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = jitter,
                            onCheckedChange = { on ->
                                jitter = on
                                MockLocationStore.setJitterEnabled(appContext, on)
                            },
                        )
                    }
                }
            }

            // Interactive Slippy Map Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MyLocation,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.mock_loc_map_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        SingleChoiceSegmentedButtonRow {
                            val providers = listOf(
                                MockLocationStore.MAP_AMAP to R.string.mock_loc_layer_amap,
                                MockLocationStore.MAP_OSM to R.string.mock_loc_layer_osm,
                            )
                            providers.forEachIndexed { idx, (mode, labelRes) ->
                                SegmentedButton(
                                    selected = mapProvider == mode,
                                    onClick = {
                                        if (mapProvider != mode) {
                                            mapProvider = mode
                                            MockLocationStore.setMapProvider(appContext, mode)
                                            if (mapReady) {
                                                webViewRef?.evaluateJavascript(
                                                    "window.setLayer($mode); window.setPin($activeLat, $activeLng);",
                                                    null,
                                                )
                                            }
                                        }
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = providers.size),
                                ) {
                                    Text(text = stringResource(labelRes), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(290.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    ) {
                        val initialLat = remember { activeLat }
                        val initialLng = remember { activeLng }
                        val initialLayer = remember { mapProvider }
                        @SuppressLint("SetJavaScriptEnabled")
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                    setBackgroundColor(android.graphics.Color.parseColor("#1c232d"))
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.loadsImagesAutomatically = true
                                    settings.blockNetworkImage = false
                                    settings.setSupportZoom(false)
                                    settings.builtInZoomControls = false
                                    settings.displayZoomControls = false
                                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    setOnTouchListener { v, event ->
                                        when (event.actionMasked) {
                                            MotionEvent.ACTION_DOWN,
                                            MotionEvent.ACTION_POINTER_DOWN,
                                            MotionEvent.ACTION_MOVE,
                                            -> v.parent?.requestDisallowInterceptTouchEvent(true)
                                            MotionEvent.ACTION_UP,
                                            MotionEvent.ACTION_CANCEL,
                                            -> v.parent?.requestDisallowInterceptTouchEvent(false)
                                        }
                                        false
                                    }
                                    addJavascriptInterface(
                                        MapBridge(activity) { lat, lng ->
                                            val label = String.format(Locale.US, "%.4f, %.4f", lat, lng)
                                            applyLocation(lat, lng, label, false)
                                        },
                                        "AndroidBridge",
                                    )
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            mapReady = true
                                            view?.evaluateJavascript(
                                                "window.initMap($activeLat, $activeLng, $mapProvider);",
                                                null,
                                            )
                                        }
                                    }
                                    loadDataWithBaseURL(
                                        "https://localhost/",
                                        buildSlippyMapHtml(initialLat, initialLng, initialLayer),
                                        "text/html",
                                        "UTF-8",
                                        null,
                                    )
                                    webViewRef = this
                                }
                            },
                            onRelease = { view ->
                                if (webViewRef === view) {
                                    webViewRef = null
                                }
                                mapReady = false
                                view.stopLoading()
                                view.destroy()
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${formatCoord(activeLat)}, ${formatCoord(activeLng)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalIconTextButton(
                            icon = Icons.Outlined.BookmarkAdd,
                            text = stringResource(R.string.mock_loc_save_fav),
                            onClick = {
                                favNameInput = if (activeLabel.isNotEmpty() && !activeLabel.contains(",")) {
                                    activeLabel
                                } else {
                                    ""
                                }
                                showAddFavDialog = true
                            },
                        )
                    }
                }
            }

            // Search + Manual Coordinates Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text(stringResource(R.string.mock_loc_search_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = runSearch,
                            enabled = !searching && searchQuery.isNotBlank(),
                        ) {
                            if (searching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = stringResource(R.string.mock_loc_search_btn),
                                )
                            }
                        }
                    }

                    if (searchResults.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column {
                                searchResults.forEachIndexed { idx, hit ->
                                    if (idx > 0) HorizontalDivider()
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                applyLocation(hit.lat, hit.lng, hit.name, true)
                                                searchResults = emptyList()
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.LocationOn,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = hit.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = hit.detail,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = latInput,
                            onValueChange = { latInput = it },
                            label = { Text(stringResource(R.string.mock_loc_lat)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = lngInput,
                            onValueChange = { lngInput = it },
                            label = { Text(stringResource(R.string.mock_loc_lng)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Button(
                        onClick = {
                            val parsedLat = latInput.trim().toDoubleOrNull()
                            val parsedLng = lngInput.trim().toDoubleOrNull()
                            if (parsedLat == null || parsedLng == null || parsedLat < -90.0 || parsedLat > 90.0 || parsedLng < -180.0 || parsedLng > 180.0) {
                                Toast.makeText(context, R.string.mock_loc_invalid_coord, Toast.LENGTH_SHORT).show()
                            } else {
                                val label = String.format(Locale.US, "%.4f, %.4f", parsedLat, parsedLng)
                                applyLocation(parsedLat, parsedLng, label, true)
                                Toast.makeText(context, R.string.mock_loc_applied, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.mock_loc_apply))
                    }
                }
            }

            // Saved Places / Presets
            Text(
                text = stringResource(R.string.mock_loc_favorites),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            )
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (favorites.isEmpty()) {
                        Text(
                            text = stringResource(R.string.mock_loc_favorites_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    } else {
                        favorites.forEachIndexed { index, fav ->
                            if (index > 0) HorizontalDivider(modifier = Modifier.padding(start = 16.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        applyLocation(fav.lat, fav.lng, fav.name, true)
                                        Toast.makeText(context, fav.name, Toast.LENGTH_SHORT).show()
                                    }
                                    .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = fav.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.4f, %.4f", fav.lat, fav.lng),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        MockLocationStore.removeFavorite(appContext, index)
                                        favorites = MockLocationStore.getFavorites(appContext)
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = stringResource(R.string.delete),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showAddFavDialog) {
        AlertDialog(
            onDismissRequest = { showAddFavDialog = false },
            title = { Text(stringResource(R.string.mock_loc_save_fav)) },
            text = {
                OutlinedTextField(
                    value = favNameInput,
                    onValueChange = { favNameInput = it },
                    label = { Text(stringResource(R.string.mock_loc_fav_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = favNameInput.trim().ifEmpty {
                            String.format(Locale.US, "%.4f, %.4f", activeLat, activeLng)
                        }
                        MockLocationStore.addFavorite(
                            appContext,
                            MockLocationStore.SavedPlace(name, activeLat, activeLng, 35f),
                        )
                        favorites = MockLocationStore.getFavorites(appContext)
                        activeLabel = name
                        MockLocationStore.setLocation(appContext, activeLat, activeLng, 35f, name)
                        showAddFavDialog = false
                    },
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddFavDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun FilledTonalIconTextButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = text, maxLines = 1)
    }
}

private fun buildSlippyMapHtml(initLat: Double, initLng: Double, initLayer: Int): String = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=1.0,user-scalable=no"/>
<style>
  html, body { margin:0; padding:0; width:100%; height:100%; overflow:hidden; background:#1c232d; touch-action:none; font-family:sans-serif; }
  #map { position:fixed; inset:0; width:100%; height:100%; overflow:hidden;
    background-image: linear-gradient(rgba(255,255,255,0.06) 1px, transparent 1px),
                      linear-gradient(90deg, rgba(255,255,255,0.06) 1px, transparent 1px);
    background-size: 32px 32px;
  }
  #tiles { position:absolute; left:0; top:0; width:100%; height:100%; pointer-events:none; }
  .tile { position:absolute; width:256px; height:256px; user-select:none; -webkit-user-drag:none; }
  #pin {
    position:absolute; left:50%; top:50%;
    width:24px; height:24px; margin-left:-12px; margin-top:-24px;
    pointer-events:none; z-index:10;
  }
  #controls { position:absolute; right:10px; bottom:10px; z-index:20; display:flex; flex-direction:column; gap:6px; }
  .zbtn {
    width:36px; height:36px; border-radius:10px; border:1px solid rgba(255,255,255,0.22);
    background:rgba(24,28,36,0.82); color:#fff; font-size:20px; font-weight:bold;
    display:flex; align-items:center; justify-content:center; cursor:pointer;
  }
</style>
</head>
<body>
<div id="map">
  <div id="tiles"></div>
  <svg id="pin" viewBox="0 0 24 24">
    <path fill="#ff3b30" stroke="#ffffff" stroke-width="1.5"
      d="M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5a2.5 2.5 0 1 1 0-5 2.5 2.5 0 0 1 0 5z"/>
  </svg>
  <div id="controls">
    <button class="zbtn" onclick="zoomBy(1)">+</button>
    <button class="zbtn" onclick="zoomBy(-1)">-</button>
  </div>
</div>
<script>
const PI = Math.PI, A = 6378245.0, EE = 0.00669342162296594323;
function outOfChina(lat, lng) {
  return lng < 72.004 || lng > 137.8347 || lat < 0.8293 || lat > 55.8271;
}
function tLat(x, y) {
  let r = -100 + 2*x + 3*y + 0.2*y*y + 0.1*x*y + 0.2*Math.sqrt(Math.abs(x));
  r += (20*Math.sin(6*x*PI) + 20*Math.sin(2*x*PI))*2/3;
  r += (20*Math.sin(y*PI) + 40*Math.sin(y/3*PI))*2/3;
  r += (160*Math.sin(y/12*PI) + 320*Math.sin(y*PI/30))*2/3;
  return r;
}
function tLng(x, y) {
  let r = 300 + x + 2*y + 0.1*x*x + 0.1*x*y + 0.1*Math.sqrt(Math.abs(x));
  r += (20*Math.sin(6*x*PI) + 20*Math.sin(2*x*PI))*2/3;
  r += (20*Math.sin(x*PI) + 40*Math.sin(x/3*PI))*2/3;
  r += (150*Math.sin(x/12*PI) + 300*Math.sin(x/30*PI))*2/3;
  return r;
}
function wgs2gcj(lat, lng) {
  if (outOfChina(lat, lng)) return [lat, lng];
  let dLat = tLat(lng - 105, lat - 35), dLng = tLng(lng - 105, lat - 35);
  let rad = lat / 180 * PI, magic = Math.sin(rad);
  magic = 1 - EE * magic * magic;
  let sq = Math.sqrt(magic);
  dLat = (dLat * 180) / ((A * (1 - EE)) / (magic * sq) * PI);
  dLng = (dLng * 180) / (A / sq * Math.cos(rad) * PI);
  return [lat + dLat, lng + dLng];
}
function gcj2wgs(lat, lng) {
  if (outOfChina(lat, lng)) return [lat, lng];
  const g = wgs2gcj(lat, lng);
  return [lat * 2 - g[0], lng * 2 - g[1]];
}

let wgsLat = $initLat, wgsLng = $initLng, layer = $initLayer, zoom = 14;
const tilesEl = document.getElementById('tiles');
const mapEl = document.getElementById('map');

function latLngToWorld(lat, lng, z) {
  const n = Math.pow(2, z) * 256;
  const x = (lng + 180) / 360 * n;
  const s = Math.sin(Math.max(-85, Math.min(85, lat)) * PI / 180);
  const y = (0.5 - Math.log((1 + s) / (1 - s)) / (4 * PI)) * n;
  return [x, y];
}
function worldToLatLng(x, y, z) {
  const n = Math.pow(2, z) * 256;
  const lng = (x / n) * 360 - 180;
  const latR = PI - 2 * PI * (y / n);
  const lat = 180 / PI * Math.atan(0.5 * (Math.exp(latR) - Math.exp(-latR)));
  return [lat, lng];
}
function dispCoord() {
  return layer === 0 ? wgs2gcj(wgsLat, wgsLng) : [wgsLat, wgsLng];
}
function setFromDisp(dLat, dLng) {
  dLat = Math.max(-85, Math.min(85, dLat));
  dLng = ((dLng + 180) % 360 + 360) % 360 - 180;
  if (layer === 0) {
    const w = gcj2wgs(dLat, dLng);
    wgsLat = w[0]; wgsLng = w[1];
  } else {
    wgsLat = dLat; wgsLng = dLng;
  }
}

const imgCache = new Map();
function tileUrl(tx, ty, z) {
  if (layer === 0) {
    const s = ((tx + ty) & 3) + 1;
    return 'https://webrd0' + s + '.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=' + tx + '&y=' + ty + '&z=' + z;
  }
  const sub = ['a','b','c'][Math.abs(tx + ty) % 3];
  return 'https://' + sub + '.tile.openstreetmap.org/' + z + '/' + tx + '/' + ty + '.png';
}

function render() {
  const W = mapEl.clientWidth || 360, H = mapEl.clientHeight || 290;
  const tileZoom = Math.max(3, Math.min(18, Math.floor(zoom)));
  const scale = Math.pow(2, zoom - tileZoom);
  const [cLat, cLng] = dispCoord();
  const [cx, cy] = latLngToWorld(cLat, cLng, tileZoom);
  const left = cx - W / (2 * scale), top = cy - H / (2 * scale);
  const originX = Math.floor(left), originY = Math.floor(top);
  const subX = left - originX, subY = top - originY;
  tilesEl.style.transformOrigin = '0 0';
  tilesEl.style.transform = 'translate3d(' + (-subX * scale) + 'px,' + (-subY * scale) + 'px,0) scale(' + scale + ')';
  const maxT = Math.pow(2, tileZoom);
  const x0 = Math.floor(left / 256), x1 = Math.floor((left + W / scale) / 256);
  const y0 = Math.max(0, Math.floor(top / 256)), y1 = Math.min(maxT - 1, Math.floor((top + H / scale) / 256));
  tilesEl.innerHTML = '';
  for (let ty = y0; ty <= y1; ty++) {
    for (let tx = x0; tx <= x1; tx++) {
      const wx = ((tx % maxT) + maxT) % maxT;
      const key = layer + '/' + tileZoom + '/' + wx + '/' + ty;
      let img = imgCache.get(key);
      if (!img) {
        img = document.createElement('img');
        img.className = 'tile';
        img.referrerPolicy = 'no-referrer';
        img.src = tileUrl(wx, ty, tileZoom);
        if (imgCache.size > 240) imgCache.clear();
        imgCache.set(key, img);
      }
      img.style.left = (tx * 256 - originX) + 'px';
      img.style.top = (ty * 256 - originY) + 'px';
      tilesEl.appendChild(img);
    }
  }
}

window.initMap = function(lat, lng, l) {
  wgsLat = lat; wgsLng = lng; layer = l; render();
};
window.setPin = function(lat, lng) {
  wgsLat = lat; wgsLng = lng; render();
};
window.setLayer = function(l) {
  layer = l; render();
};
window.zoomBy = function(d) {
  zoom = Math.max(3, Math.min(18, Math.round(zoom) + d));
  render();
};

const pointers = new Map();
let dragging = false, pinching = false, suppressTap = false, moved = 0, sx = 0, sy = 0, startCx = 0, startCy = 0;
let pinchStartDist = 1, pinchStartZoom = zoom, pinchAnchorLat = wgsLat, pinchAnchorLng = wgsLng;

function notifyPicked() {
  if (window.AndroidBridge && window.AndroidBridge.onMapPicked) {
    window.AndroidBridge.onMapPicked(wgsLat, wgsLng);
  }
}
function down(x, y) {
  dragging = true; moved = 0; sx = x; sy = y;
  const [cLat, cLng] = dispCoord();
  [startCx, startCy] = latLngToWorld(cLat, cLng, zoom);
}
function move(x, y) {
  if (!dragging) return;
  const dx = x - sx, dy = y - sy;
  moved = Math.max(moved, Math.abs(dx) + Math.abs(dy));
  const [dLat, dLng] = worldToLatLng(startCx - dx, startCy - dy, zoom);
  setFromDisp(dLat, dLng);
  render();
}
function up(x, y) {
  if (!dragging) return;
  dragging = false;
  if (!suppressTap && moved < 8) {
    const W = mapEl.clientWidth || 360, H = mapEl.clientHeight || 290;
    const [cLat, cLng] = dispCoord();
    const [cx, cy] = latLngToWorld(cLat, cLng, zoom);
    const rect = mapEl.getBoundingClientRect();
    const tapX = cx - W / 2 + (x - rect.left);
    const tapY = cy - H / 2 + (y - rect.top);
    const [dLat, dLng] = worldToLatLng(tapX, tapY, zoom);
    setFromDisp(dLat, dLng);
    render();
  }
  notifyPicked();
}

mapEl.addEventListener('pointerdown', e => {
  if (e.target.classList && e.target.classList.contains('zbtn')) return;
  pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  try { mapEl.setPointerCapture(e.pointerId); } catch (_) {}
  if (pointers.size === 1) {
    suppressTap = false;
    down(e.clientX, e.clientY);
  } else if (pointers.size === 2) {
    dragging = false;
    pinching = true;
    suppressTap = true;
    const pts = Array.from(pointers.values());
    const mx = (pts[0].x + pts[1].x) / 2, my = (pts[0].y + pts[1].y) / 2;
    pinchStartDist = Math.max(1, Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y));
    pinchStartZoom = zoom;
    const W = mapEl.clientWidth || 360, H = mapEl.clientHeight || 290;
    const rect = mapEl.getBoundingClientRect();
    const [cLat, cLng] = dispCoord();
    const [cx, cy] = latLngToWorld(cLat, cLng, zoom);
    [pinchAnchorLat, pinchAnchorLng] = worldToLatLng(cx - W / 2 + (mx - rect.left), cy - H / 2 + (my - rect.top), zoom);
  }
});
window.addEventListener('pointermove', e => {
  if (pointers.has(e.pointerId)) {
    pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
  }
  if (pinching && pointers.size >= 2) {
    const pts = Array.from(pointers.values());
    const dist = Math.max(1, Math.hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y));
    zoom = Math.max(3, Math.min(18, pinchStartZoom + Math.log2(dist / pinchStartDist)));
    const mx = (pts[0].x + pts[1].x) / 2, my = (pts[0].y + pts[1].y) / 2;
    const W = mapEl.clientWidth || 360, H = mapEl.clientHeight || 290;
    const rect = mapEl.getBoundingClientRect();
    const [ax, ay] = latLngToWorld(pinchAnchorLat, pinchAnchorLng, zoom);
    const [dLat, dLng] = worldToLatLng(ax - (mx - rect.left) + W / 2, ay - (my - rect.top) + H / 2, zoom);
    setFromDisp(dLat, dLng);
    render();
  } else if (dragging && pointers.size === 1 && pointers.has(e.pointerId)) {
    move(e.clientX, e.clientY);
  }
});
function endPointer(e) {
  if (!pointers.has(e.pointerId)) return;
  pointers.delete(e.pointerId);
  if (pinching) {
    if (pointers.size < 2) {
      pinching = false;
      notifyPicked();
      if (pointers.size === 1) {
        const rem = pointers.values().next().value;
        down(rem.x, rem.y);
        moved = 999;
      }
    }
  } else if (dragging) {
    if (e.type === 'pointerup') {
      up(e.clientX, e.clientY);
    } else {
      dragging = false;
    }
  }
}
window.addEventListener('pointerup', endPointer);
window.addEventListener('pointercancel', endPointer);
window.addEventListener('resize', render);
window.addEventListener('load', render);
if (window.ResizeObserver) {
  new ResizeObserver(render).observe(mapEl);
}
render();
</script>
</body>
</html>
""".trimIndent()
