package app.echotest

/** The rate of every sound in the test. */
const val SAMPLE_RATE = 48_000

/** One part of a take. The person follows [title] and [detail] while it runs. */
enum class Step(val seconds: Int, val title: String, val detail: String) {
    Settle(2, "Get ready", "Hold the device as you do for a movie."),
    Room(3, "Stay quiet", "This records the room."),
    Voice(7, "Read this out loud", READING),
    Pause(1, "Stop talking", "The movie comes next."),
    Movie(14, "Stay quiet", "This records the movie sound that reaches the microphone."),
    Both(11, "Read this out loud, as loud as before", READING),
}

private const val READING =
    "The last train leaves at nine, so we meet at the old bridge before eight. Bring the blue bag, " +
        "two bottles of water and a warm jacket, because the wind gets cold near the river."

/** Where each step sits in a take, in samples. */
object TestPlan {
    val seconds = Step.entries.sumOf { it.seconds }
    val totalSamples = seconds * SAMPLE_RATE

    /** The movie plays from here to the end of the take. */
    val movieStart = startOf(Step.Movie)
    val movieSeconds = Step.Movie.seconds + Step.Both.seconds

    fun startOf(step: Step): Int = Step.entries.take(step.ordinal).sumOf { it.seconds } * SAMPLE_RATE

    fun stepAt(sample: Int): Step =
        Step.entries.last { startOf(it) <= sample.coerceAtLeast(0) }

    /**
     * The samples of [step] that count. The first second is left out, because the person needs a moment
     * to react and the speaker plays late. A canceller also needs time to learn the room, so the movie
     * step leaves out its first 4 seconds.
     */
    fun measured(step: Step): IntRange {
        val start = startOf(step)
        val skipped = if (step == Step.Movie) 4 else 1
        return start + skipped * SAMPLE_RATE until start + step.seconds * SAMPLE_RATE
    }
}
