package splittheline.scanner.camera

import splittheline.core.Bytes

/**
 * Makes single decisions out of a stream of pictures. A camera sees the same code many times a second,
 * and one ticket must give one answer.
 *
 * After an answer nothing else is read until the code has been taken away for a moment, or somebody has
 * asked for the next one. An answer that needs attention only goes away when it is dismissed.
 *
 * @param earlier a code that was read on the page before. It may still be in front of the camera, and
 *     must not be taken for the next one.
 * @param now milliseconds on a clock that never goes back
 */
class CodeGate(earlier: Bytes? = null, private val now: () -> Long) {
    private enum class Step { READY, DECIDING, ANSWERED, DISMISSED }

    private var step = if (earlier == null) Step.READY else Step.DISMISSED
    private var isStillThere = false
    private var lastSeen = now()
    private var answeredAt = 0L
    private var mustBeDismissed = false

    /** The last code that a decision was asked for, until it has left the picture. */
    var code: Bytes? = earlier
        private set

    val isAnswered: Boolean get() = step == Step.ANSWERED

    /** The last code was dismissed, but it is still in front of the camera. */
    val waitsForRemoval: Boolean get() = step == Step.DISMISSED && isStillThere

    /**
     * @param seen what is in the picture, or null
     * @return a code to decide on. The answer has to be reported with [answered].
     */
    fun onPicture(seen: Bytes?): Bytes? {
        val time = now()
        val wasGone = time - lastSeen >= GONE_MILLIS
        if (seen != null) {
            lastSeen = time
        }
        when (step) {
            Step.DECIDING -> return null
            Step.ANSWERED -> {
                val seenLongEnough = time - answeredAt >= SHOWN_MILLIS
                if (seen != null || !wasGone || !seenLongEnough || mustBeDismissed) return null
                step = Step.READY
                code = null
                return null
            }
            Step.DISMISSED -> if (seen == code || (seen == null && !wasGone)) {
                isStillThere = isStillThere || seen != null
                return null
            }
            Step.READY -> Unit
        }
        step = if (seen == null) Step.READY else Step.DECIDING
        code = seen
        return seen
    }

    fun answered(mustBeDismissed: Boolean) {
        check(step == Step.DECIDING)
        step = Step.ANSWERED
        this.mustBeDismissed = mustBeDismissed
        answeredAt = now()
        lastSeen = answeredAt
    }

    /** Somebody has asked for the next code. */
    fun dismiss() {
        if (step == Step.ANSWERED) {
            isStillThere = now() - lastSeen < GONE_MILLIS
            step = if (isStillThere) Step.DISMISSED else Step.READY
            if (!isStillThere) code = null
        }
    }

    companion object {
        /** Readers miss single pictures, so a code only counts as gone after this time. */
        const val GONE_MILLIS = 800L

        /** An answer stays at least this long, however quickly the ticket is taken away. */
        const val SHOWN_MILLIS = 1_500L
    }
}
