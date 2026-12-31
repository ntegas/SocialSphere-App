package com.aistudio.socialsphere.crmlxb.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aistudio.socialsphere.crmlxb.R
import com.aistudio.socialsphere.crmlxb.ui.theme.AppleTheme
import com.aistudio.socialsphere.crmlxb.utils.AddressGeocoder
import com.aistudio.socialsphere.crmlxb.utils.AddressQuery
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Точка адреса на карте: метка стоит в центре экрана, двигается карта. Координаты вводить не нужно. */
@Composable
internal fun MapPointPicker(
    start: LatLng?,
    query: AddressQuery,
    onDismiss: () -> Unit,
    onPicked: (LatLng) -> Unit,
) {
    val context = LocalContext.current
    val gmsAvailable = remember(context) {
        try {
            com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) ==
                com.google.android.gms.common.ConnectionResult.SUCCESS
        } catch (e: Exception) { false }
    }
    val camera = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(start ?: LatLng(45.0, 15.0), if (start != null) 17f else 3f)
    }
    // Точки ещё нет: открываем карту у введённого адреса или хотя бы у города.
    LaunchedEffect(Unit) {
        if (start != null || query.isBlank) return@LaunchedEffect
        val before = camera.position
        val found = withContext(Dispatchers.IO) {
            AddressGeocoder.locate(context, query)?.let { it to 17f }
                ?: AddressGeocoder.locate(context, AddressQuery("", "", query.city, "", query.country))?.let { it to 12f }
        }
        // Пользователь уже сдвинул карту сам — не перебиваем.
        if (found != null && camera.position == before) {
            camera.position = CameraPosition.fromLatLngZoom(LatLng(found.first.lat, found.first.lng), found.second)
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(AppleTheme.colors.groupedBackground).safeDrawingPadding()) {
            Text(
                stringResource(R.string.ce_map_pick), fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium, color = AppleTheme.colors.label,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp)
            )
            Text(
                stringResource(if (gmsAvailable) R.string.ce_map_pick_hint else R.string.map_unavailable),
                style = MaterialTheme.typography.bodySmall, color = AppleTheme.colors.secondaryLabel,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (gmsAvailable) {
                    GoogleMap(
                        modifier = Modifier.fillMaxSize(),
                        cameraPositionState = camera,
                        uiSettings = MapUiSettings(zoomControlsEnabled = true, myLocationButtonEnabled = false, mapToolbarEnabled = false),
                    )
                    // Остриё метки (низ значка) — ровно в центре карты.
                    Icon(
                        Icons.Default.LocationOn, null, tint = AppleTheme.colors.red,
                        modifier = Modifier.size(48.dp).offset(y = (-22).dp)
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_cancel)) }
                Button(
                    onClick = { onPicked(camera.position.target) }, enabled = gmsAvailable, modifier = Modifier.weight(1f)
                ) { Text(stringResource(R.string.ce_map_pick_done)) }
            }
        }
    }
}
