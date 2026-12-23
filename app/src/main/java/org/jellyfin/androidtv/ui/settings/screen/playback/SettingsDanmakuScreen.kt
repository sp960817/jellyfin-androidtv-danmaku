package org.jellyfin.androidtv.ui.settings.screen.playback

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.jellyfin.androidtv.R
import org.jellyfin.androidtv.preference.UserPreferences
import org.jellyfin.androidtv.ui.base.Text
import org.jellyfin.androidtv.ui.base.form.Checkbox
import org.jellyfin.androidtv.ui.base.form.RangeControl
import org.jellyfin.androidtv.ui.base.list.ListButton
import org.jellyfin.androidtv.ui.base.list.ListControl
import org.jellyfin.androidtv.ui.base.list.ListSection
import org.jellyfin.androidtv.ui.navigation.focus.focusKey
import org.jellyfin.androidtv.ui.settings.compat.rememberPreference
import org.jellyfin.androidtv.ui.settings.composable.SettingsColumn
import org.koin.compose.koinInject
import kotlin.math.roundToInt

@Composable
fun SettingsDanmakuScreen() {
	val preferences = koinInject<UserPreferences>()
	var enabled by rememberPreference(preferences, UserPreferences.danmakuEnabled)
	var source by rememberPreference(preferences, UserPreferences.danmakuApiUrl)
	var fontSize by rememberPreference(preferences, UserPreferences.danmakuFontSize)
	var opacity by rememberPreference(preferences, UserPreferences.danmakuOpacity)
	var displayArea by rememberPreference(preferences, UserPreferences.danmakuDisplayArea)
	var speed by rememberPreference(preferences, UserPreferences.danmakuSpeed)
	var offset by rememberPreference(preferences, UserPreferences.danmakuTimeOffset)
	var allowOverlap by rememberPreference(preferences, UserPreferences.danmakuAllowOverlap)
	var editingSource by remember { mutableStateOf(false) }

	if (editingSource) {
		DanmakuSourceEditor(source) { value ->
			// Save synchronously on keyboard completion, remote Back and dismissal.
			preferences[UserPreferences.danmakuApiUrl] = value
			source = value
			editingSource = false
		}
	}

	SettingsColumn {
		item {
			ListSection(
				overlineContent = { Text(stringResource(R.string.pref_playback).uppercase()) },
				headingContent = { Text(stringResource(R.string.pref_danmaku)) },
			)
		}
		item {
			ListButton(
				headingContent = { Text(stringResource(R.string.pref_danmaku_enabled)) },
				captionContent = { Text(stringResource(R.string.pref_danmaku_enabled_description)) },
				trailingContent = { Checkbox(checked = enabled) },
				onClick = { enabled = !enabled },
				modifier = Modifier.focusKey("danmaku_enabled"),
			)
		}
		item {
			ListButton(
				headingContent = { Text(stringResource(R.string.pref_danmaku_api_url)) },
				// The URL may contain a token; keep it inside the editor only.
				captionContent = { Text(stringResource(R.string.pref_danmaku_api_url_description)) },
				onClick = { editingSource = true },
				modifier = Modifier.focusKey("danmaku_api_url"),
			)
		}
		item {
			DanmakuRange(R.string.pref_danmaku_font_size, "danmaku_font_size", fontSize.toFloat(), 16f, 40f, 2f, fontSize.toString()) {
				fontSize = it.roundToInt()
			}
		}
		item {
			DanmakuRange(R.string.pref_danmaku_opacity, "danmaku_opacity", opacity.toFloat(), 20f, 100f, 5f, "$opacity%") {
				opacity = it.roundToInt()
			}
		}
		item {
			DanmakuRange(R.string.pref_danmaku_display_area, "danmaku_display_area", displayArea.toFloat(), 25f, 100f, 25f, "$displayArea%") {
				displayArea = it.roundToInt()
			}
		}
		item {
			DanmakuRange(R.string.pref_danmaku_speed, "danmaku_speed", speed, 0.5f, 2f, 0.25f, "${speed}x") { speed = it }
		}
		item {
			DanmakuRange(R.string.pref_danmaku_time_offset, "danmaku_time_offset", offset.toFloat(), -30_000f, 30_000f, 500f, "%+.1fs".format(offset / 1000f)) {
				offset = it.toLong()
			}
		}
		item {
			ListButton(
				headingContent = { Text(stringResource(R.string.pref_danmaku_allow_overlap)) },
				captionContent = { Text(stringResource(R.string.pref_danmaku_allow_overlap_description)) },
				trailingContent = { Checkbox(checked = allowOverlap) },
				onClick = { allowOverlap = !allowOverlap },
				modifier = Modifier.focusKey("danmaku_allow_overlap"),
			)
		}
	}
}

@Composable
private fun DanmakuRange(title: Int, key: String, value: Float, min: Float, max: Float, step: Float, label: String, onChange: (Float) -> Unit) {
	val interactionSource = remember { MutableInteractionSource() }
	ListControl(
		headingContent = { Text(stringResource(title)) },
		captionContent = { Text(label) },
		interactionSource = interactionSource,
		modifier = Modifier.focusKey(key),
	) {
		RangeControl(
			modifier = Modifier.fillMaxWidth().height(4.dp),
			interactionSource = interactionSource,
			min = min,
			max = max,
			stepForward = step,
			value = value,
			onValueChange = onChange,
		)
	}
}

@Composable
private fun DanmakuSourceEditor(initialValue: String, onSave: (String) -> Unit) {
	val context = LocalContext.current
	val save by rememberUpdatedState(onSave)
	DisposableEffect(context) {
		val input = EditText(context).apply {
			inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
			setSingleLine(true)
			imeOptions = EditorInfo.IME_ACTION_DONE
			setText(initialValue)
			setSelection(text.length)
		}
		val dialog = AlertDialog.Builder(context)
			.setTitle(R.string.pref_danmaku_api_url)
			.setMessage(R.string.pref_danmaku_api_url_description)
			.setView(input)
			.setPositiveButton(android.R.string.ok, null)
			.create()
		dialog.setOnDismissListener { save(input.text.toString().trim()) }
		input.setOnEditorActionListener { _, action, _ ->
			if (action == EditorInfo.IME_ACTION_DONE) {
				dialog.dismiss()
				true
			} else false
		}
		dialog.show()
		input.requestFocus()
		onDispose { dialog.dismiss() }
	}
}
