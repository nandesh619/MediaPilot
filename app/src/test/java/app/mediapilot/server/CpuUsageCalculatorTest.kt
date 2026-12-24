package app.mediapilot.server

import org.junit.Assert.*
import org.junit.Test

class CpuUsageCalculatorTest {
    @Test fun parserExcludesGuestCountersAlreadyIncludedInUserTime() {
        val parsed = CpuUsageCalculator.parseProcStat("cpu 100 20 30 400 10 5 6 7 90 8")
        assertEquals(CpuCounters(idle = 410, total = 578), parsed)
    }

    @Test fun parserRejectsMissingCpuFieldsAndNonNumericCounters() {
        assertNull(CpuUsageCalculator.parseProcStat("cpu 1 2"))
        assertNull(CpuUsageCalculator.parseProcStat("cpu 1 2 3 nope 5"))
        assertNull(CpuUsageCalculator.parseProcStat("cpu -1 2 3 4 5"))
        assertNull(CpuUsageCalculator.parseProcStat("intr 1 2 3 4"))
    }

    @Test fun firstSampleReturnsUnknownInsteadOfInventingZeroUsage() {
        assertNull(CpuUsageCalculator.usagePercent(null, CpuCounters(100, 200)))
    }

    @Test fun counterResetOrInvalidIdleDeltaReturnsUnknown() {
        assertNull(CpuUsageCalculator.usagePercent(CpuCounters(100, 200), CpuCounters(90, 210)))
        assertNull(CpuUsageCalculator.usagePercent(CpuCounters(100, 200), CpuCounters(120, 210)))
        assertNull(CpuUsageCalculator.usagePercent(CpuCounters(100, 200), CpuCounters(100, 200)))
    }

    @Test fun computesBoundedUsageFromValidCounterDeltas() {
        assertEquals(50.0, CpuUsageCalculator.usagePercent(CpuCounters(100, 200), CpuCounters(110, 220))!!, 0.0001)
        assertEquals(0.0, CpuUsageCalculator.usagePercent(CpuCounters(100, 200), CpuCounters(120, 220))!!, 0.0001)
        assertEquals(100.0, CpuUsageCalculator.usagePercent(CpuCounters(100, 200), CpuCounters(100, 220))!!, 0.0001)
    }
}
