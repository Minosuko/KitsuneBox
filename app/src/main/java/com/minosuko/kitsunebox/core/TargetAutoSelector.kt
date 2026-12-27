package com.minosuko.kitsunebox.core

/** Result of one automatic replacement-target decision. */
sealed interface TargetDecision {
    /** Only this family is enabled and actually running; switch to its write path automatically. */
    data class Active(val family: ModuleFamily, val path: String) : TargetDecision

    /** Both families are running: ask the user to confirm instead of choosing for them. */
    data object Conflict : TargetDecision

    /** No confirmable active family (no Root, not installed, not running, disabled with a leftover process). */
    data object Uncertain : TargetDecision
}

/**
 * Decides the replacement target from runtime evidence.
 *
 * Only "installed, enabled and running" counts as active. A disabled / pending-removal module
 * with a leftover process must not count as active (or as cleanly not running), so it maps to
 * [TargetDecision.Uncertain]. Both families running takes highest priority and returns
 * [TargetDecision.Conflict].
 */
object TargetAutoSelector {
    fun decide(load: ModuleLoadStatus): TargetDecision {
        if (load.tsRunning && load.omkRunning) return TargetDecision.Conflict
        if (load.tsRunning) {
            return if (load.tsInstalled && load.tsEnabled) {
                TargetDecision.Active(ModuleFamily.TRICKY_STORE, TrickyStoreScanner.TS_TARGET)
            } else {
                TargetDecision.Uncertain
            }
        }
        if (load.omkRunning) {
            return if (load.omkInstalled && load.omkEnabled) {
                TargetDecision.Active(ModuleFamily.OH_MY_KEYMINT, TrickyStoreScanner.OMK_TARGET)
            } else {
                TargetDecision.Uncertain
            }
        }
        return TargetDecision.Uncertain
    }
}
