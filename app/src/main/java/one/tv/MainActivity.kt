package one.tv

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.media.tv.TvView
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import one.tv.hbbtv.HbbTvLauncher

data class DigitalTdtChannel(
    val id: Long,
    val inputId: String,
    val number: Int?,
    val name: String
)

class MainActivity : Activity() {
    private lateinit var tvView: TvView
    private lateinit var hudLabel: TextView
    private var channels: List<DigitalTdtChannel> = emptyList()
    private var currentIndex = 0
    private var debugInfo = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        tvView = TvView(this)
        hudLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            textSize = 18f
            setPadding(24, 16, 24, 16)
        }
        root.addView(tvView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(hudLabel, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
        setContentView(root)
        try {
            channels = loadDigitalTdtChannels()
            if (channels.isEmpty()) {
                hudLabel.text = "Sin canales TDT digitales\n$debugInfo"
            }
        } catch (failure: SecurityException) {
            hudLabel.text = "Sin acceso a la lista de canales TDT: ${failure.message}"
        }
    }

    override fun onStart() {
        super.onStart()
        val returned = HbbTvLauncher.takeReturn(this)
        if (returned != null && channels.isNotEmpty()) {
            val foundIndex = channels.indexOfFirst { it.id == returned.id }
            if (foundIndex >= 0) {
                currentIndex = foundIndex
            }
        }
        tuneChannelAt(currentIndex)
    }

    override fun onStop() {
        HbbTvLauncher.cancel(this)
        tvView.reset()
        super.onStop()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val activeChannel = channels.getOrNull(currentIndex)
        if (activeChannel != null && HbbTvLauncher.handle(
                this,
                event,
                activeChannel.inputId,
                activeChannel.id,
                activeChannel.name
            )
        ) {
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && channels.isNotEmpty()) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_DPAD_UP -> {
                    tuneChannelAt((currentIndex + 1) % channels.size)
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    tuneChannelAt((currentIndex - 1 + channels.size) % channels.size)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun tuneChannelAt(index: Int) {
        val channel = channels.getOrNull(index) ?: return
        currentIndex = index
        tvView.reset()
        tvView.tune(channel.inputId, TvContract.buildChannelUri(channel.id), Bundle())
        hudLabel.text = "${channel.name} (${channel.inputId})"
    }

    private fun loadDigitalTdtChannels(): List<DigitalTdtChannel> {
        val permGranted = checkSelfPermission("android.permission.READ_TV_LISTINGS") == PackageManager.PERMISSION_GRANTED
        val manager = getSystemService(Context.TV_INPUT_SERVICE) as TvInputManager
        val tunerIds = manager.tvInputList
            .filter { it.type == TvInputInfo.TYPE_TUNER || it.id.contains("TDT", ignoreCase = true) }
            .map { it.id }
            .toSet()

        val list = mutableListOf<DigitalTdtChannel>()
        val sampleInputs = linkedSetOf<String>()
        var totalRows = 0

        contentResolver.query(TvContract.Channels.CONTENT_URI, null, null, null, null)?.use { cursor ->
            totalRows = cursor.count
            val idIdx = cursor.getColumnIndex("_id")
            val inputIdx = cursor.getColumnIndex(TvContract.Channels.COLUMN_INPUT_ID)
            val nameIdx = cursor.getColumnIndex(TvContract.Channels.COLUMN_DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(TvContract.Channels.COLUMN_DISPLAY_NUMBER)
            val typeIdx = cursor.getColumnIndex(TvContract.Channels.COLUMN_SERVICE_TYPE)

            while (cursor.moveToNext()) {
                val id = if (idIdx >= 0) cursor.getLong(idIdx) else cursor.position.toLong()
                val inputId = if (inputIdx >= 0) cursor.getString(inputIdx).orEmpty() else ""
                if (inputId.isNotEmpty() && sampleInputs.size < 6) {
                    sampleInputs += inputId
                }
                val svcType = if (typeIdx >= 0) cursor.getString(typeIdx) else null
                if (svcType == TvContract.Channels.SERVICE_TYPE_AUDIO) continue

                val matchesTuner = tunerIds.contains(inputId) || inputId.contains("TDT", ignoreCase = true)
                if (matchesTuner) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } else null
                    val numStr = if (numIdx >= 0) cursor.getString(numIdx) else null
                    list += DigitalTdtChannel(
                        id = id,
                        inputId = inputId,
                        number = numStr?.toIntOrNull(),
                        name = name ?: "Canal $id"
                    )
                }
            }
        }

        debugInfo = "READ_TV_LISTINGS=$permGranted | totalChannels=$totalRows | inputsEnTabla=${sampleInputs.joinToString(", ")}"
        return list.sortedWith(compareBy({ it.number ?: Int.MAX_VALUE }, { it.id }))
    }
}
