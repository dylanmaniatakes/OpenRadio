package com.roip.mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.roip.mobile.data.HardwareButtonAction
import com.roip.mobile.data.HardwareButtonInput
import com.roip.mobile.ui.RoipApp

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private var hardwarePttDown = false
    private val mappedButtonDown = mutableSetOf<HardwareButtonInput>()
    private var lastKnobEventAt = 0L
    private var lastKnobSignature = ""
    private var lastKnobBroadcastAt = 0L

    private val hardwareControlReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            val input = hardwareInputForBroadcast(action)
            HardwareInputDiagnostics.note("broadcast $action -> ${input?.title ?: "unmapped"}")
            if (input != null) {
                val mappedAction = viewModel.hardwareButtonActionFor(input)
                if (mappedAction != HardwareButtonAction.DEFAULT) {
                    val pressed = action in HARDWARE_DOWN_ACTIONS
                    handleMappedHardwareButton(input, mappedAction, pressed, source = action)
                    return
                }
            }
            when (action) {
                ACTION_PTT_DOWN,
                ACTION_PTT_KEY_DOWN,
                ACTION_INTERPHONE_PTT_DOWN,
                ACTION_VIDEO_DOWN -> handleHardwarePtt(pressed = true, source = action)

                ACTION_PTT_UP,
                ACTION_PTT_KEY_UP,
                ACTION_INTERPHONE_PTT_UP,
                ACTION_VIDEO_UP -> handleHardwarePtt(pressed = false, source = action)

                ACTION_KNOB_TIMER,
                ACTION_KNOB_CHANNEL -> handleKnobRotation(intent, action)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        enterRadioOsMode()
        registerHardwarePttReceiver()
        setContent {
            RoipApp(viewModel)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enterRadioOsMode()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val mappedInput = event.hardwareButtonInput()
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            HardwareInputDiagnostics.note(
                "key ${KeyEvent.keyCodeToString(event.keyCode)} " +
                    "(code ${event.keyCode}, scan ${event.scanCode}) -> " +
                    (mappedInput?.title ?: "unmapped")
            )
        }
        if (mappedInput != null) {
            val mappedAction = viewModel.hardwareButtonActionFor(mappedInput)
            if (mappedAction != HardwareButtonAction.DEFAULT) {
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            handleMappedHardwareButton(
                                input = mappedInput,
                                action = mappedAction,
                                pressed = true,
                                source = KeyEvent.keyCodeToString(event.keyCode)
                            )
                        }
                        return true
                    }

                    KeyEvent.ACTION_UP -> {
                        handleMappedHardwareButton(
                            input = mappedInput,
                            action = mappedAction,
                            pressed = false,
                            source = KeyEvent.keyCodeToString(event.keyCode)
                        )
                        return true
                    }
                }
            }
        }

        if (event.isKnobVolumeKey()) {
            // Decoupled from the rotary knob: the volume keys always mean Android volume. A knob that
            // also emits key events right after its own broadcast is swallowed by the dedupe window.
            val withinKnobBurst =
                SystemClock.elapsedRealtime() - lastKnobBroadcastAt < KNOB_VOLUME_DEDUPE_MS
            if (!withinKnobBurst && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val direction = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
                viewModel.handleVolumeKey(context = this, direction = direction, source = KeyEvent.keyCodeToString(event.keyCode))
            }
            return true
        }

        if (event.isHardwarePttKey()) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) {
                        handleHardwarePtt(
                            pressed = true,
                            source = KeyEvent.keyCodeToString(event.keyCode)
                        )
                    }
                    return true
                }

                KeyEvent.ACTION_UP -> {
                    handleHardwarePtt(
                        pressed = false,
                        source = KeyEvent.keyCodeToString(event.keyCode)
                    )
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        runCatching {
            unregisterReceiver(hardwareControlReceiver)
        }
        if (hardwarePttDown) {
            viewModel.handleHardwarePtt(this, pressed = false, source = "activity-destroy")
            hardwarePttDown = false
        }
        mappedButtonDown.toList().forEach { input ->
            handleMappedHardwareButton(
                input = input,
                action = viewModel.hardwareButtonActionFor(input),
                pressed = false,
                source = "activity-destroy"
            )
        }
        super.onDestroy()
    }

    private fun registerHardwarePttReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_PTT_DOWN)
            addAction(ACTION_PTT_UP)
            addAction(ACTION_PTT_KEY_DOWN)
            addAction(ACTION_PTT_KEY_UP)
            addAction(ACTION_INTERPHONE_PTT_DOWN)
            addAction(ACTION_INTERPHONE_PTT_UP)
            addAction(ACTION_VIDEO_DOWN)
            addAction(ACTION_VIDEO_UP)
            addAction(ACTION_KNOB_TIMER)
            addAction(ACTION_KNOB_CHANNEL)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(hardwareControlReceiver, filter, RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(hardwareControlReceiver, filter)
        }
    }

    private fun enterRadioOsMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun handleHardwarePtt(pressed: Boolean, source: String) {
        if (hardwarePttDown == pressed) {
            return
        }

        hardwarePttDown = pressed
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "Hardware PTT ${if (pressed) "down" else "up"} from $source")
        }
        viewModel.handleHardwarePtt(this, pressed, source)
    }

    private fun handleMappedHardwareButton(
        input: HardwareButtonInput,
        action: HardwareButtonAction,
        pressed: Boolean,
        source: String
    ) {
        if (action.momentary) {
            if (pressed && !mappedButtonDown.add(input)) {
                return
            }
            if (!pressed && !mappedButtonDown.remove(input)) {
                return
            }
        } else if (!pressed) {
            return
        }

        if (BuildConfig.DEBUG) {
            Log.i(TAG, "Mapped ${input.title} ${if (pressed) "down" else "up"} from $source to ${action.title}")
        }
        viewModel.handleMappedHardwareButton(
            context = this,
            inputName = input.name,
            actionName = action.name,
            pressed = pressed,
            source = source
        )
    }

    private fun handleKnobRotation(intent: Intent, source: String) {
        lastKnobBroadcastAt = SystemClock.elapsedRealtime()
        val directionFromExtra = readFirstKnobExtra(intent, KNOB_DIRECTION_KEYS)
        val direction = directionFromExtra ?: 1
        val steps = readFirstKnobExtra(intent, KNOB_STEP_KEYS)?.takeIf { it != 0 } ?: 1
        val signature = "$source:$direction:$steps"
        val now = SystemClock.elapsedRealtime()
        if (signature == lastKnobSignature && now - lastKnobEventAt < KNOB_DUPLICATE_WINDOW_MS) {
            return
        }
        lastKnobSignature = signature
        lastKnobEventAt = now

        if (BuildConfig.DEBUG) {
            Log.i(KNOB_TAG, "Knob rotation source=$source direction=$direction steps=$steps extras=${intent.describeExtras()}")
        }
        viewModel.handleKnobRotation(
            context = this,
            direction = direction,
            steps = steps,
            source = source
        )
    }

    private fun readFirstKnobExtra(intent: Intent, keys: List<String>): Int? {
        val extras = intent.extras ?: return null
        for (key in keys) {
            if (!extras.containsKey(key)) {
                continue
            }
            val value = extras.knobValue(key).toKnobIntOrNull()
            if (key == "timer" && value == 0) {
                continue
            }
            return value
        }
        return null
    }

    private fun Intent.describeExtras(): String {
        val extras = extras ?: return "none"
        return extras.keySet().joinToString(prefix = "{", postfix = "}") { key ->
            "$key=${extras.knobValue(key)}"
        }
    }

    @Suppress("DEPRECATION")
    private fun Bundle.knobValue(key: String): Any? {
        return get(key)
    }

    private fun Any?.toKnobIntOrNull(): Int? {
        return when (this) {
            is Int -> this
            is Long -> this.toInt()
            is Short -> this.toInt()
            is Byte -> this.toInt()
            is Float -> this.toInt()
            is Double -> this.toInt()
            is Boolean -> if (this) 1 else -1
            is String -> when (lowercase()) {
                "up", "right", "cw", "clockwise", "+", "plus", "raise", "higher" -> 1
                "down", "left", "ccw", "counterclockwise", "counter-clockwise", "-", "minus", "lower" -> -1
                else -> toIntOrNull()
            }
            else -> null
        }
    }

    private fun KeyEvent.isHardwarePttKey(): Boolean {
        return keyCode in HARDWARE_PTT_KEY_CODES
    }

    private fun KeyEvent.isKnobVolumeKey(): Boolean {
        return keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
    }

    private fun KeyEvent.hardwareButtonInput(): HardwareButtonInput? {
        return when (keyCode) {
            KEYCODE_PTT_COMPAT -> HardwareButtonInput.PTT
            KeyEvent.KEYCODE_CAMERA -> HardwareButtonInput.CAMERA
            KeyEvent.KEYCODE_HEADSETHOOK -> HardwareButtonInput.HEADSET
            KeyEvent.KEYCODE_STEM_PRIMARY -> HardwareButtonInput.STEM
            KeyEvent.KEYCODE_F1 -> HardwareButtonInput.F1
            KeyEvent.KEYCODE_F2 -> HardwareButtonInput.F2
            KeyEvent.KEYCODE_F3 -> HardwareButtonInput.F3
            KeyEvent.KEYCODE_F4 -> HardwareButtonInput.F4
            KeyEvent.KEYCODE_BUTTON_L1 -> HardwareButtonInput.GAME_L1
            KeyEvent.KEYCODE_BUTTON_R1 -> HardwareButtonInput.GAME_R1
            KeyEvent.KEYCODE_VOLUME_UP -> HardwareButtonInput.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> HardwareButtonInput.VOLUME_DOWN
            else -> null
        }
    }

    private fun hardwareInputForBroadcast(action: String): HardwareButtonInput? {
        return when (action) {
            ACTION_PTT_DOWN,
            ACTION_PTT_UP,
            ACTION_PTT_KEY_DOWN,
            ACTION_PTT_KEY_UP,
            ACTION_INTERPHONE_PTT_DOWN,
            ACTION_INTERPHONE_PTT_UP -> HardwareButtonInput.PTT
            ACTION_VIDEO_DOWN,
            ACTION_VIDEO_UP -> HardwareButtonInput.VIDEO
            else -> null
        }
    }

    private companion object {
        private const val TAG = "OpenRadioPtt"
        private const val ACTION_PTT_DOWN = "android.intent.action.PTT.down"
        private const val ACTION_PTT_UP = "android.intent.action.PTT.up"
        private const val ACTION_PTT_KEY_DOWN = "com.android.ptt.key.down"
        private const val ACTION_PTT_KEY_UP = "com.android.ptt.key.up"
        private const val ACTION_INTERPHONE_PTT_DOWN = "com.interphone.ptt.down"
        private const val ACTION_INTERPHONE_PTT_UP = "com.interphone.ptt.up"
        private const val ACTION_VIDEO_DOWN = "android.intent.action.ACTION_VIDEO_DOWN"
        private const val ACTION_VIDEO_UP = "android.intent.action.ACTION_VIDEO_UP"
        private const val ACTION_KNOB_TIMER = "dmr.knob.TIMER"
        private const val ACTION_KNOB_CHANNEL = "com.android.knobkey.channel"
        private const val KEYCODE_PTT_COMPAT = 130
        private const val KNOB_TAG = "OpenRadioKnob"
        private const val KNOB_DUPLICATE_WINDOW_MS = 10L
        private const val KNOB_VOLUME_DEDUPE_MS = 300L

        private val KNOB_DIRECTION_KEYS = listOf("direction", "rotation", "delta", "value", "step", "change", "timer")
        private val KNOB_STEP_KEYS = listOf("steps", "count", "amount")
        private val HARDWARE_DOWN_ACTIONS = setOf(
            ACTION_PTT_DOWN,
            ACTION_PTT_KEY_DOWN,
            ACTION_INTERPHONE_PTT_DOWN,
            ACTION_VIDEO_DOWN
        )

        private val HARDWARE_PTT_KEY_CODES = setOf(
            KEYCODE_PTT_COMPAT,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_CAMERA,
            KeyEvent.KEYCODE_F1,
            KeyEvent.KEYCODE_F2,
            KeyEvent.KEYCODE_F3,
            KeyEvent.KEYCODE_F4,
            KeyEvent.KEYCODE_STEM_PRIMARY,
            KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_R1
        )
    }
}

/**
 * Last hardware input the activity saw, shown in the button mapper.
 *
 * The CJ-1's side keys can arrive as a key event or as a vendor broadcast, and which keycode the
 * vendor keylayout uses is device specific. Reporting the raw value is how a "wrong button" report
 * gets turned into a mapping entry instead of a guess.
 */
object HardwareInputDiagnostics {
    private val state = androidx.compose.runtime.mutableStateOf<String?>(null)

    val lastEvent: String?
        get() = state.value

    fun note(description: String) {
        state.value = description
        if (BuildConfig.DEBUG) {
            Log.i("OpenRadioInput", description)
        }
    }
}
