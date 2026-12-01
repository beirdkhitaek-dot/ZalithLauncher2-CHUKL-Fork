/*
 * Zalith Launcher 2
 * Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/gpl-3.0.txt>.
 */

package com.movtery.zalithlauncher.game.perf

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.movtery.zalithlauncher.path.PathManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.lwjgl.glfw.CallbackBridge
import java.io.File
import java.util.Locale

/**
 * Performance Lab recorder (added by the Chukl fork, 2026-12-01).
 * Samples the game once per second and compares the run with the previous one.
 */
object PerfRecorder {
    private data class Run(val seconds: Int, val average: Float, val lowest: Int, val stutters: Int, val worstMs: Int)

    var isRecording by mutableStateOf(false)
        private set
    /** Result text to show, null when there is nothing to show */
    var report by mutableStateOf<String?>(null)
        private set

    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var job: Job? = null
    private val samples = mutableListOf<Int>()
    private var stutters = 0
    private var worstMs = 0
    private var maxHeat = 0

    private val lastRunFile get() = File(PathManager.DIR_LAUNCHER_LOGS, "perf_last_run.txt")

    fun start(context: Context) {
        if (isRecording) return
        val power = context.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        samples.clear()
        stutters = 0
        worstMs = 0
        maxHeat = 0
        isRecording = true
        job = scope.launch {
            // let the menu close before measuring
            delay(3000L)
            CallbackBridge.takeFrameStats()
            while (isActive) {
                delay(1000L)
                val fps = CallbackBridge.getCurrentFps()
                val stats = CallbackBridge.takeFrameStats()
                if (fps > 0) samples.add(fps)
                stutters += (stats shr 32).toInt()
                worstMs = maxOf(worstMs, stats.toInt())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    maxHeat = maxOf(maxHeat, power.currentThermalStatus)
                }
            }
        }
    }

    fun stop() {
        if (!isRecording) return
        job?.cancel()
        isRecording = false
        if (samples.size < 10) {
            report = "Too short. Record for at least 15 seconds."
            return
        }
        val run = Run(samples.size, samples.average().toFloat(), samples.min(), stutters, worstMs)
        val previous = readLast()
        save(run)
        report = buildString {
            appendLine(describe("This run", run))
            if (previous != null) {
                appendLine()
                appendLine(describe("Previous run", previous))
                appendLine()
                appendLine(String.format(Locale.US, "Average FPS change: %+.1f", run.average - previous.average))
            }
            appendLine()
            append(
                when {
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> "Heat: not available on this Android version"
                    maxHeat == PowerManager.THERMAL_STATUS_NONE -> "Heat: Android reported no slowdown"
                    maxHeat == PowerManager.THERMAL_STATUS_LIGHT -> "Heat: light"
                    else -> "Heat: the phone was hot and may have slowed down"
                }
            )
        }
    }

    fun dismissReport() {
        report = null
    }

    private fun describe(title: String, run: Run) = String.format(
        Locale.US,
        "%s (%d s)\nAverage FPS: %.1f\nLowest second: %d\nFreezes over 0.1 s: %d\nWorst freeze: %d ms",
        title, run.seconds, run.average, run.lowest, run.stutters, run.worstMs
    )

    private fun save(run: Run) {
        runCatching {
            lastRunFile.writeText("${run.seconds},${run.average},${run.lowest},${run.stutters},${run.worstMs}")
        }
    }

    private fun readLast(): Run? = runCatching {
        val v = lastRunFile.readText().trim().split(",")
        Run(v[0].toInt(), v[1].toFloat(), v[2].toInt(), v[3].toInt(), v[4].toInt())
    }.getOrNull()
}
