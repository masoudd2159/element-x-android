/*
 * Copyright (c) 2026 Poopak
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package extension

import org.gradle.api.DefaultTask
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileCollection
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

fun Configuration.elementCallArchives(vararg modules: String): FileCollection = incoming.artifactView {
    componentFilter { it is ModuleComponentIdentifier && it.group == "io.element.android" && it.module in modules }
    attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "aar")
}.files

@CacheableTask
abstract class GenerateElementCallAssetsTask @Inject constructor(
    private val exec: ExecOperations,
    private val fileSystem: FileSystemOperations,
) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val archive: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val translations: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val script: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mergedAssets: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val input = mergedAssets.get().asFile
        val output = outputDirectory.get().asFile
        val inputPath = input.canonicalFile.toPath()
        val outputPath = output.canonicalFile.toPath()
        check(!outputPath.startsWith(inputPath) && !inputPath.startsWith(outputPath)) {
            "Element Call asset input and output directories must be separate: $input and $output"
        }
        fileSystem.sync {
            from(input)
            into(output)
        }
        exec.exec {
            // Read the patch source from the merger, even when a previous run left a patched output.
            commandLine("python3", script.get().asFile, archive.singleFile, translations.get().asFile, input, output)
        }
    }
}
