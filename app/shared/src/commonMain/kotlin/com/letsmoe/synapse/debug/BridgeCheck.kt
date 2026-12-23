package com.letsmoe.synapse.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.chart.createChartGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TRACK_SECONDS = 30
private const val TRACK_BPM = 128
private const val TRACK_SAMPLE_RATE = 22050

/** Debug panel proving the native generator is reachable from Kotlin. */
@Composable
fun BridgeCheck() {
    var resultText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        DebugButton(label = "Generate test chart", onClick = { scope.launch { resultText = checkBridge() } })
        BasicText(
            text = resultText,
            style = TextStyle(color = Color.White, fontSize = 16.sp),
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

@Composable
private fun DebugButton(label: String, onClick: () -> Unit) {
    BasicText(
        text = label,
        style = TextStyle(color = Color.White, fontSize = 18.sp),
        modifier = Modifier
            .background(Color.Black)
            .border(1.dp, Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    )
}

private suspend fun checkBridge(): String {
    val resultText = withContext(Dispatchers.Default) { describeGeneratedChart() }
    println("SynapseBridgeCheck: $resultText")
    return resultText
}

private fun describeGeneratedChart(): String {
    try {
        val chart = generateTestChart()
        return "${chart.noteList.size} notes at ${chart.bpm} BPM"
    } catch (exception: Exception) {
        return "Failed: ${exception.message}"
    }
}

/** Blocks while the native generator analyzes the synthetic track. */
fun generateTestChart(): Chart {
    val generator = createChartGenerator()
    val samples = SyntheticClickTrack.generate(TRACK_SECONDS, TRACK_BPM, TRACK_SAMPLE_RATE)
    val handle = generator.analyze(samples, TRACK_SAMPLE_RATE)

    try {
        return generator.buildChart(handle, Difficulty.Normal)
    } finally {
        generator.release(handle)
    }
}
