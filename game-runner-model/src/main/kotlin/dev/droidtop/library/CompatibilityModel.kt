package dev.droidtop.library

/** Upstream evidence supports the platform, never a particular game or installed device. */
data class PlatformRecommendation(
    val reason: String,
    val source: String,
    val minAndroidApi: Int? = null,
    val requires64Bit: Boolean = false,
) {
    /** Only measured minimum OS/ABI facts can rule out current provider releases. */
    fun deviceRequirementMismatch(androidApi: Int, supports64Bit: Boolean): String? = when {
        minAndroidApi != null && androidApi < minAndroidApi -> "Current release requires a newer Android version"
        requires64Bit && !supports64Bit -> "Current release requires a 64-bit Android system"
        else -> null
    }

    companion object {
        fun checked(
            version: Int?, scope: String?, recommended: Boolean?, reason: String?, source: String?,
            minAndroidApi: Int? = null, requires64Bit: Boolean? = null,
        ): PlatformRecommendation? =
            if (version == 1 && scope == "platform" && recommended == true && !reason.isNullOrBlank() &&
                (minAndroidApi == null || minAndroidApi in 1..1000) && requires64Bit != false &&
                !source.isNullOrBlank() && runCatching { java.net.URI(source).let { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null } }.getOrDefault(false)
            ) PlatformRecommendation(reason, source, minAndroidApi, requires64Bit == true) else null
    }
}

enum class CompatibilityAvailability {
    INSTALLED, CATALOGUED_NOT_INSTALLED, READY, NEEDS_SETUP, NOT_ON_DEVICE, NOT_FOR_GAME,
}

data class CompatibilityRow(
    val id: String,
    val label: String,
    val availability: CompatibilityAvailability,
    val selected: Boolean = false,
    val reason: String? = null,
    val recommendation: PlatformRecommendation? = null,
    val recommendedByRuntime: Boolean = false,
    val action: RunnerAction? = null,
)

data class RomCompatibilityCandidate(
    val id: String,
    val packageName: String,
    val label: String,
    val installed: Boolean,
    val recommendation: PlatformRecommendation? = null,
    val deviceRequirementMismatch: String? = null,
)

object CompatibilityProjection {
    /** One app row per system/package. Preserve the selected preset ID and never turn an unknown package into installed. */
    fun rom(candidates: List<RomCompatibilityCandidate>, selectedId: String?): List<CompatibilityRow> =
        candidates.groupBy { it.packageName }.values.map { variants ->
            val selected = variants.firstOrNull { it.id == selectedId && it.installed }
            val evidence = variants.firstOrNull { it.recommendation != null }
            val row = selected ?: evidence ?: variants.first()
            CompatibilityRow(
                id = row.id,
                label = row.label,
                availability = when {
                    row.installed -> CompatibilityAvailability.INSTALLED
                    evidence?.deviceRequirementMismatch != null -> CompatibilityAvailability.NOT_ON_DEVICE
                    else -> CompatibilityAvailability.CATALOGUED_NOT_INSTALLED
                },
                reason = evidence?.deviceRequirementMismatch,
                selected = selected != null,
                recommendation = evidence?.recommendation,
            )
        }.sortedWith(compareByDescending<CompatibilityRow> { it.selected }
            .thenBy { it.availability == CompatibilityAvailability.NOT_ON_DEVICE }
            .thenByDescending { it.recommendation != null }.thenBy { it.availability != CompatibilityAvailability.INSTALLED }
            .thenBy { it.label.lowercase() }.thenBy { it.id })

    fun pc(options: List<RunnerOption>, engine: GameEngine?, selected: GameLaunchStrategy?): List<CompatibilityRow> {
        val preferred = RunnerAvailability.resolve(options, null, engine)?.option?.takeIf { it.selectable }?.strategy
        return options.map { option ->
            CompatibilityRow(
                id = option.strategy.name,
                label = option.strategy.displayName(engine),
                availability = when (option.state) {
                    RunnerState.READY -> CompatibilityAvailability.READY
                    RunnerState.NEEDS_SETUP -> CompatibilityAvailability.NEEDS_SETUP
                    RunnerState.NOT_ON_THIS_DEVICE -> CompatibilityAvailability.NOT_ON_DEVICE
                    RunnerState.NOT_FOR_THIS_GAME -> CompatibilityAvailability.NOT_FOR_GAME
                },
                selected = option.strategy == selected && option.selectable,
                reason = listOfNotNull(option.reason, option.caveat).takeIf { it.isNotEmpty() }?.joinToString("\n"),
                recommendedByRuntime = option.strategy == preferred,
                action = option.action.takeIf { option.state == RunnerState.NEEDS_SETUP },
            )
        }
    }
}
