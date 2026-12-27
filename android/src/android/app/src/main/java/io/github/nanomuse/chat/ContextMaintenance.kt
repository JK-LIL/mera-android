package io.github.nanomuse.chat

/** A user's choice for one run, including its tool turns and fallback routes. */
enum class ContextCompactIntent { DEFAULT, COMPACT_ONCE, SEND_DIRECT }

/** A run's bounded summary attempts, independent of the provider's performance target. */
class ContextMaintenance(
    private val maxCompactions: Int = 3,
    private val intent: ContextCompactIntent = ContextCompactIntent.DEFAULT,
    private val autoCompactEnabled: () -> Boolean = { false },
) {
    enum class Action { PROCEED, COMPACTED, STOP }

    var attempts: Int = 0
        private set
    var softDeferred: Boolean = false
        private set
    private var usedCalibrationProbe = false
    var calibrationProbeGranted: Boolean = false
        private set

    init { require(maxCompactions > 0) }

    /**
     * The caller trims locally before this check and remeasures after installing a summary.
     * A failed early summary must not block an input that still leaves output space. At most
     * one request may probe a calibration-only overflow; actual oversized inputs still stop.
     * Cancellation propagates, including while preparing the replacement request.
     */
    suspend fun check(
        budget: ContextBudget.Plan,
        measure: () -> Int,
        measureUncalibrated: () -> Int = measure,
        compact: suspend (tokens: Int, attempt: Int) -> Boolean,
    ): Action {
        calibrationProbeGranted = false
        if (budget.window <= 0) return Action.PROCEED
        val tokens = measure()
        val atHardLimit = tokens >= budget.hardLimit
        val explicit = intent == ContextCompactIntent.COMPACT_ONCE && attempts == 0
        if (!explicit && !atHardLimit && (softDeferred || !budget.needsCompaction(tokens))) {
            return Action.PROCEED
        }
        if (!canAttempt(budget)) {
            return capacityAction(budget, tokens, measureUncalibrated())
        }

        attempts += 1
        val installed = compact(tokens, attempts)
        val afterTokens = measure()
        if (!installed || afterTokens >= tokens) {
            softDeferred = true
            val action = capacityAction(budget, afterTokens, measureUncalibrated())
            return if (installed && action == Action.PROCEED) Action.COMPACTED else action
        }
        // A reduced but still large request gets another bounded check before being sent.
        // A partial reduction below the capacity reserve resumes without another soft attempt.
        softDeferred = afterTokens >= budget.compactThreshold
        return Action.COMPACTED
    }

    /** A rejected request may be retried only after local preparation shrinks it within budget. */
    internal suspend fun recoverOverflow(
        budget: ContextBudget.Plan,
        measure: () -> Int,
        forceTrim: suspend (afterCheckpoint: Boolean) -> Unit,
        compact: suspend () -> Boolean,
    ): Boolean {
        val rejected = measure()
        fun fitsAndSmaller(): Boolean {
            val current = measure()
            return current < rejected && (budget.window <= 0 || current < budget.hardLimit)
        }

        forceTrim(false)
        if (fitsAndSmaller()) return true
        if (!canAttempt(budget)) return false

        attempts += 1
        if (!compact()) return false
        forceTrim(true)
        return fitsAndSmaller()
    }

    private fun canAttempt(budget: ContextBudget.Plan): Boolean {
        if (!budget.canCompact || attempts >= maxCompactions) return false
        return when (intent) {
            ContextCompactIntent.DEFAULT -> autoCompactEnabled()
            ContextCompactIntent.COMPACT_ONCE -> attempts == 0
            ContextCompactIntent.SEND_DIRECT -> false
        }
    }

    private fun capacityAction(budget: ContextBudget.Plan, measured: Int, raw: Int): Action {
        if (measured < budget.hardLimit) return Action.PROCEED
        if (!usedCalibrationProbe && raw < budget.hardLimit) {
            usedCalibrationProbe = true
            calibrationProbeGranted = true
            return Action.PROCEED
        }
        return Action.STOP
    }
}
