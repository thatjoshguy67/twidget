package com.tjg.twidget.buildlogic

import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.process.ExecOperations

/** Re-evaluate HEAD even on configuration cache hits, without invalidating it for clock changes. */
abstract class DebugBuildTimestamp : ValueSource<String, DebugBuildTimestamp.Parameters> {
    interface Parameters : ValueSourceParameters {
        val useClock: Property<Boolean>
        val versionFile: RegularFileProperty
    }

    @get:Inject abstract val exec: ExecOperations

    override fun obtain(): String {
        val versionFile = parameters.versionFile.get().asFile
        val instant = if (parameters.useClock.get()) {
            Instant.now()
        } else {
            val root = versionFile.parentFile
            val output = ByteArrayOutputStream()
            // Source archives and IDE installations without Git still need a stable label.
            val seconds = if (root.resolve(".git").exists()) runCatching {
                exec.exec {
                    workingDir(root)
                    commandLine("git", "log", "-1", "--format=%ct", "HEAD")
                    standardOutput = output
                }
                output.toString().trim().toLong()
            }.getOrNull() else null
            seconds?.let(Instant::ofEpochSecond) ?: Instant.ofEpochMilli(versionFile.lastModified())
        }
        return DateTimeFormatter.ofPattern("yyyyMMdd.HHmm")
            .withZone(ZoneId.of("Europe/London")).format(instant)
    }
}
