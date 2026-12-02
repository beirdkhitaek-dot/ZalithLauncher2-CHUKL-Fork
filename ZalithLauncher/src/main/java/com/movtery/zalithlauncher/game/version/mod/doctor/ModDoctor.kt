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

package com.movtery.zalithlauncher.game.version.mod.doctor

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Mod Doctor (added by the Chukl fork, 2026-12-02).
 * Quickly scans mod jars for things that usually break on Android.
 * It only reads the files. It never changes them.
 */
object ModDoctor {
    enum class Level { PROBLEM, WARNING, NOTE }
    data class Finding(val level: Level, val text: String)
    data class FileReport(val fileName: String, val findings: List<Finding>)
    data class Result(val checked: Int, val reports: List<FileReport>)

    private const val MAX_NESTED_JAR = 40 * 1024 * 1024
    private const val MAX_CLASS = 3 * 1024 * 1024
    private const val CLASS_BUDGET = 80L * 1024 * 1024
    private const val MAX_DEPTH = 2

    /** Window and desktop features that do not exist on Android */
    private val desktopApis = listOf(
        "java/awt/Desktop" to "Desktop (open links or files)",
        "java/awt/SystemTray" to "system tray",
        "java/awt/Toolkit" to "AWT toolkit",
        "java/awt/FileDialog" to "file dialog",
        "java/awt/Frame" to "desktop window",
        "javax/swing/" to "Swing windows",
        "org/lwjgl/util/tinyfd" to "native file dialog"
    ).map { it.first.toByteArray(Charsets.US_ASCII) to it.second }

    private val processApis = listOf("java/lang/ProcessBuilder", "java/lang/Runtime")
        .map { it.toByteArray(Charsets.US_ASCII) }
    private val windowsCommands = listOf("cmd.exe", "powershell")
        .map { it.toByteArray(Charsets.US_ASCII) }

    private class Collector {
        val windowsNatives = sortedSetOf<String>()
        val macNatives = sortedSetOf<String>()
        val x86Natives = sortedSetOf<String>()
        var hasArmNative = false
        val desktop = sortedSetOf<String>()
        var startsPrograms = false
        var windowsCommand = false
        var maxClassMajor = 0
        var classBudget = CLASS_BUDGET
    }

    fun scan(dir: File): Result {
        val files = dir.listFiles { f ->
            f.isFile && (f.name.endsWith(".jar") || f.name.endsWith(".jar.disabled"))
        }?.sortedBy { it.name } ?: emptyList()

        val reports = files.mapNotNull { file ->
            val report = runCatching { scanJar(file) }.getOrElse {
                FileReport(file.name, listOf(Finding(Level.WARNING, "Could not read this file.")))
            }
            report.takeIf { it.findings.isNotEmpty() }
        }
        return Result(files.size, reports)
    }

    fun format(result: Result): String = buildString {
        val problems = result.reports.count { r -> r.findings.any { it.level == Level.PROBLEM } }
        val warnings = result.reports.count { r ->
            r.findings.none { it.level == Level.PROBLEM } && r.findings.any { it.level == Level.WARNING }
        }
        if (result.checked == 0) {
            append("No mod files (.jar) found in this version.")
            return@buildString
        }
        append("Checked ${result.checked} mod file(s).\n")
        if (result.reports.isEmpty()) {
            append("No Android problems found.")
        } else {
            append("Problems: $problems, warnings: $warnings.")
        }
        result.reports.sortedBy { r -> r.findings.minOf { it.level.ordinal } }.forEach { report ->
            append("\n\n").append(report.fileName)
            report.findings.sortedBy { it.level.ordinal }.forEach {
                val label = when (it.level) {
                    Level.PROBLEM -> "PROBLEM"
                    Level.WARNING -> "Warning"
                    Level.NOTE -> "Note"
                }
                append("\n  ").append(label).append(": ").append(it.text)
            }
        }
        append("\n\nThis is a quick check. It cannot find every problem, and a warning does not always mean a crash.")
    }

    private fun scanJar(file: File): FileReport {
        val c = Collector()
        file.inputStream().buffered().use { scanZip(ZipInputStream(it), 0, c) }
        return FileReport(file.name, findings(c))
    }

    private fun findings(c: Collector): List<Finding> {
        val list = mutableListOf<Finding>()
        val foreign = buildList {
            if (c.windowsNatives.isNotEmpty()) add("Windows (${c.windowsNatives.take(2).joinToString()})")
            if (c.macNatives.isNotEmpty()) add("Mac (${c.macNatives.take(2).joinToString()})")
            if (c.x86Natives.isNotEmpty()) add("PC processors (${c.x86Natives.take(2).joinToString()})")
        }
        if (foreign.isNotEmpty() && !c.hasArmNative) {
            list += Finding(
                Level.PROBLEM,
                "Contains native files only for ${foreign.joinToString(" and ")}. None are made for a phone, so they cannot run."
            )
        }
        if (c.windowsCommand) {
            list += Finding(Level.PROBLEM, "Runs Windows commands (cmd.exe or PowerShell), which do not exist on Android.")
        }
        if (c.desktop.isNotEmpty()) {
            list += Finding(
                Level.WARNING,
                "Uses PC-only features: ${c.desktop.joinToString()}. They usually crash or do nothing on Android."
            )
        }
        if (c.startsPrograms) {
            list += Finding(Level.WARNING, "Can start other programs. A PC program will not run on a phone.")
        }
        if (c.maxClassMajor >= 65) {
            list += Finding(Level.NOTE, "Needs Java ${c.maxClassMajor - 44} or newer. Make sure the game uses a matching Java.")
        }
        return list
    }

    private fun scanZip(zip: ZipInputStream, depth: Int, c: Collector) {
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            val name = entry.name
            val lower = name.lowercase()
            when {
                lower.endsWith(".jar") -> if (depth < MAX_DEPTH) {
                    readLimited(zip, MAX_NESTED_JAR)?.let { bytes ->
                        scanZip(ZipInputStream(ByteArrayInputStream(bytes)), depth + 1, c)
                    }
                }
                lower.endsWith(".class") -> if (c.classBudget > 0) {
                    readLimited(zip, MAX_CLASS)?.let { examineClass(name, it, c) }
                }
                lower.endsWith(".dll") -> c.windowsNatives += name.substringAfterLast('/')
                lower.endsWith(".dylib") || lower.endsWith(".jnilib") -> c.macNatives += name.substringAfterLast('/')
                lower.endsWith(".so") || lower.contains(".so.") -> examineSo(name, zip, c)
            }
        }
    }

    private fun examineSo(name: String, stream: InputStream, c: Collector) {
        val header = ByteArray(20)
        var read = 0
        while (read < header.size) {
            val n = stream.read(header, read, header.size - read)
            if (n < 0) break
            read += n
        }
        if (read < 20) return
        val isElf = header[0] == 0x7F.toByte() && header[1] == 'E'.code.toByte() &&
                header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte()
        if (!isElf) return
        val machine = (header[18].toInt() and 0xFF) or ((header[19].toInt() and 0xFF) shl 8)
        val short = name.substringAfterLast('/')
        when (machine) {
            0xB7 -> c.hasArmNative = true
            0x3E, 0x03 -> c.x86Natives += short
        }
    }

    private fun examineClass(name: String, bytes: ByteArray, c: Collector) {
        c.classBudget -= bytes.size
        if (!name.startsWith("META-INF/versions/") && bytes.size >= 8) {
            val major = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
            if (major > c.maxClassMajor) c.maxClassMajor = major
        }
        if (contains(bytes, JAVA_AWT) || contains(bytes, SWING) || contains(bytes, TINYFD)) {
            desktopApis.forEach { (needle, label) ->
                if (contains(bytes, needle)) c.desktop += label
            }
        }
        if (!c.startsPrograms && processApis.any { contains(bytes, it) }) c.startsPrograms = true
        if (!c.windowsCommand && windowsCommands.any { contains(bytes, it) }) c.windowsCommand = true
    }

    private val JAVA_AWT = "java/awt/".toByteArray(Charsets.US_ASCII)
    private val SWING = "javax/swing/".toByteArray(Charsets.US_ASCII)
    private val TINYFD = "org/lwjgl/util/tinyfd".toByteArray(Charsets.US_ASCII)

    private fun readLimited(stream: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        val first = needle[0]
        val last = haystack.size - needle.size
        var i = 0
        while (i <= last) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return true
            }
            i++
        }
        return false
    }
}
