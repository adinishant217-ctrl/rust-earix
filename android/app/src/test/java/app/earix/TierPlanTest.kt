package app.earix

import app.earix.extract.TierPlan
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The fallback order is a product decision from the audit, not an implementation
 * detail: a build that drops a tier must fail here rather than degrade silently.
 */
class TierPlanTest {
    @Test
    fun `three tiers exist in the recorded order`() {
        assertEquals(listOf("pipepipe-local", "pipepipe.dev", "brave"), TierPlan.tiers())
    }

    @Test
    fun `remote tier is the second attempt`() {
        assertEquals(TierPlan.REMOTE, TierPlan.tiers()[1])
    }
}
