package io.entisgls.launcher.sdl

import java.util.Locale

/**
 * Patch loading, rewritten from scratch in 1.0.3.
 *
 * The decision used to be scattered: the launcher picked the EXE, each engine
 * guessed its own encoding, and companion patch files were nobody's job. The
 * result was that the small patch loader (euphoria_sc.exe) failed to load, the
 * launcher fell back to the original EXE, and the text encoding went back to
 * auto. It is now one pipeline:
 *
 *   directory file list + manual selection
 *     -> [resolve] computes the full [Plan] once
 *     -> each runtime only executes the Plan, no guessing
 *
 * The Plan carries the launch EXE, the original EXE, companion patch files
 * (.pack/.dll/.noa/.ain), the text encoding hint, and whether this is a patch
 * launch. Manual selection wins; if the manually picked file is missing it falls
 * back to the auto-detected patch EXE (not the original), and only when there is
 * none to the original or the auto pick.
 */
object PatchLoader {

    data class Plan(
        /** Launch EXE (real top-level file name); empty means let the runtime detect it. */
        val exe: String,
        /** Original EXE for a patch EXE, empty when none. */
        val originalExe: String,
        /** Companion patch files (same-stem .pack/.dll/.noa/.ain), real file names. */
        val companions: List<String>,
        /** Text encoding hint: gbk / big5, null when this is not a patch launch. */
        val textEncoding: String?,
        /** Whether this is a patch launch (the launch EXE carries a marker). */
        val isPatch: Boolean,
        /** Whether the manual selection applied (false means the manual file was missing and it fell back to auto). */
        val manualApplied: Boolean,
        /** Patch data files or patch directories (game_chs.ain, init2/ etc.), real names. */
        val patchFiles: List<String> = emptyList(),
    ) {
        /** Resource packages among the companions (.pack/.noa), injected as the highest-priority archive. */
        val patchArchives: List<String>
            get() = companions.filter {
                val lower = it.lowercase(Locale.ROOT)
                lower.endsWith(".pack") || lower.endsWith(".noa")
            }
    }

    /**
     * [names] holds file names from the game directory top level and one level
     * down; [manualExe] is the launch EXE the user picked (empty means auto).
     * Matching against real file names is case-insensitive.
     */
    fun resolve(names: Collection<String>, manualExe: String): Plan {
        val topLevel = names.filter { !it.contains('/') }
        val manual = topLevel.firstOrNull {
            manualExe.isNotBlank() && it.equals(manualExe, ignoreCase = true)
        }
        val autoPatch = ChinesePatchExe.detect(names)
        val exe = manual ?: autoPatch.orEmpty()
        val exeIsPatch = exe.isNotEmpty() && ChinesePatchExe.isChinesePatchExe(exe)
        // Patch data files are detected separately: a patch package or directory
        // without a patch EXE used to trigger nothing at all. It now counts as a
        // patch launch, with the encoding decided from the patch file.
        val patchFiles = ChinesePatchExe.patchFiles(names)
        val isPatch = exeIsPatch || patchFiles.isNotEmpty()
        return Plan(
            exe = exe,
            originalExe = if (exeIsPatch) {
                ChinesePatchExe.originalExe(names, exe).orEmpty()
            } else {
                ""
            },
            companions = if (exeIsPatch) ChinesePatchExe.companions(names, exe) else emptyList(),
            textEncoding = when {
                exeIsPatch -> ChinesePatchExe.textEncoding(exe)
                patchFiles.isNotEmpty() -> ChinesePatchExe.patchFileEncoding(patchFiles.first())
                else -> null
            },
            isPatch = isPatch,
            manualApplied = manual != null,
            patchFiles = patchFiles,
        )
    }
}
