package app.mediapilot.server

/** Linux /proc/stat CPU counters. Guest time is already included in user/nice. */
internal data class CpuCounters(val idle: Long, val total: Long)

internal object CpuUsageCalculator {
    fun parseProcStat(line: String): CpuCounters? = runCatching {
        val fields = line.trim().split(Regex("\\s+"))
        if (fields.firstOrNull() != "cpu" || fields.size < 5) return null
        val values = fields.drop(1).map { it.toLong().also { value -> require(value >= 0L) } }
        val total = values.take(8).fold(0L, Math::addExact)
        val idle = Math.addExact(values[3], values.getOrElse(4) { 0L })
        CpuCounters(idle, total)
    }.getOrNull()

    fun usagePercent(previous: CpuCounters?, current: CpuCounters): Double? {
        if (previous == null || current.total <= previous.total || current.idle < previous.idle) return null
        val totalDelta = current.total - previous.total
        val idleDelta = current.idle - previous.idle
        if (idleDelta > totalDelta) return null
        return ((1.0 - idleDelta.toDouble() / totalDelta.toDouble()) * 100.0)
            .takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
    }
}
