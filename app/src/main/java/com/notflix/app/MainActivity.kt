package com.notflix.app

import android.content.pm.ActivityInfo
import android.app.PictureInPictureParams
import android.util.Rational
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.security.MessageDigest
import android.view.KeyEvent
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.notflix.app.ui.AppRoot
import com.notflix.app.ui.components.VolumeHud
import com.notflix.app.ui.components.VolumeOverlay
import com.notflix.app.ui.screens.player.PlayerKeyBus
import com.notflix.app.ui.theme.NotflixTheme

class MainActivity : ComponentActivity() {

    companion object {
        private const val EXPECTED_SIGNATURE_SHA256 =
            "80cb863dbe927ba211c68817be0f3da8eb0d45df14546ffa795dc14a46924e4e"
        // Proje sonlandirildi: uygulama acilista yalnizca sonlandirma ekranini gosterir.
        private const val TERMINATED = true
    }

    private var activePlayer = false

    // Gercek PiP durumu (pencere olceginden degil, sistem bildiriminden).
    // Bu sayede kucuk ekranli TV'lerde kontroller yanlis likte kaybolmuyor.
    private val _pipActive = mutableStateOf(false)
    val pipActive: State<Boolean> get() = _pipActive

    private val audioManager: AudioManager by lazy {
        getSystemService(AUDIO_SERVICE) as AudioManager
    }
    private var lastAudibleVolume: Int = -1

    fun setPlayerActive(active: Boolean) { activePlayer = active }

    override fun onPictureInPictureModeChanged(
        inPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(inPictureInPictureMode, newConfig)
        _pipActive.value = inPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (activePlayer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode) {
            runCatching {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        volumeControlStream = AudioManager.STREAM_MUSIC
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        setContent {
            NotflixTheme {
                if (TERMINATED) {
                    TerminationScreen()
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black)
                            .windowInsetsPadding(WindowInsets.displayCutout)
                    ) {
                        AppRoot()
                        VolumeOverlay()
                    }
                }
            }
        }
    }

    // Hardware volume keys are consumed here so the Android system volume panel never appears;
    // the app draws its own centered indicator instead.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Sonlandirma ekraninda hicbir tus uygulama akisina ulasmaz.
        if (TERMINATED) return super.dispatchKeyEvent(event)
        val keyCode = event.keyCode
        // Bazi Google TV kumandalari ve set-top-box kumandalari yon tuslerini
        // SYSTEM_NAVIGATION_* koduyla gonderir; Compose bu kodlari tanimaz.
        // Onleri DPAD_*'a cevirerek kumanda her cihazda ayni calisir.
        val mapped = when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_DPAD_CENTER
            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
            KeyEvent.KEYCODE_SYSTEM_NAVIGATION_UP -> KeyEvent.KEYCODE_DPAD_UP
            KeyEvent.KEYCODE_SYSTEM_NAVIGATION_DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
            KeyEvent.KEYCODE_SYSTEM_NAVIGATION_LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
            KeyEvent.KEYCODE_SYSTEM_NAVIGATION_RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
            else -> 0
        }
        // Oynatıcı ekranı varsa kumanda/klavye tuşları odaktan bağımsız
        // burada yakalanır; kontroller gizli olsa bile tuşlar çalışır.
        // Basma, bırakma ve tekrar sayacı aynen iletilir (basılı tutarak sarma).
        val effective = if (mapped != 0) mapped else keyCode
        if (PlayerKeyBus.dispatch(effective, event.action, event.repeatCount)) {
            return true
        }
        // Emulator/PC keyboards: ESC acts as Back. If the on-screen keyboard is
        // open, the first press only dismisses it (TV remotes behave the same way).
        if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event.action == KeyEvent.ACTION_UP) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                if (imm?.isAcceptingText == true) {
                    imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
                } else {
                    onBackPressedDispatcher.onBackPressed()
                }
            }
            return true
        }
        if (mapped != 0) {
            return super.dispatchKeyEvent(KeyEvent(event.action, mapped))
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val direction = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                    AudioManager.ADJUST_RAISE
                } else {
                    AudioManager.ADJUST_LOWER
                }
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
                VolumeHud.show(streamLevel())
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                if (current > 0) {
                    lastAudibleVolume = current
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                } else {
                    val restore = lastAudibleVolume
                        .takeIf { it > 0 }
                        ?: (maximum / 2).coerceAtLeast(1)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, restore, 0)
                }
                VolumeHud.show(streamLevel())
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun streamLevel(): Float {
        val maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (maximum <= 0) return 0f
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maximum
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}

@Composable
private fun TerminationScreen() {
    // Don tusu sonlandirma ekranini kapatamaz.
    BackHandler(enabled = true) { }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = 48.dp, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 780.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "NOTFLİX",
                color = Color(0xFFE50914),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 6.sp
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Proje sonlandırılmıştır",
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                lineHeight = 44.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(3.dp)
                    .background(Color(0xFFE50914))
            )
            Spacer(modifier = Modifier.height(22.dp))
            Text(
                text = "Bu proje, forumlarda izinsiz olarak paylaşıldığı için sonlandırılmıştır.",
                color = Color(0xFFE8E8E8),
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                lineHeight = 30.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "İtibar zedeleyici bu tür izinsiz paylaşımlara izin verilemez. Paylaşımlar devam ederse gerekli güncellemeler yapılarak uygulama kalıcı olarak sonlandırılacaktır.",
                color = Color(0xFF9E9E9E),
                fontSize = 17.sp,
                textAlign = TextAlign.Center,
                lineHeight = 26.sp
            )
            Spacer(modifier = Modifier.height(22.dp))
            Text(
                text = "NOTFLİX Ekibi",
                color = Color(0xFF6E6E6E),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
        }
    }
}
