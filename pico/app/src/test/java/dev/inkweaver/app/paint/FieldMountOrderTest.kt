package dev.inkweaver.app.paint

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldMountOrderTest {

    @Test
    fun ordersOpaqueBeforeFieldsBeforeTransparentBeforeMoversBeforeShadows() {
        val batches = listOf("op1" to false, "tr1" to true, "op2" to false, "tr2" to true)
        val fields = listOf("grass_sun", "grass_shade", "flowers")
        val movers = listOf("crane", "butterfly")

        val plan = MeadowMount.assignDrawOrders(
            batches = batches,
            isTransparent = { it.second },
            fields = fields,
            movers = movers,
            hasShadows = true,
            startOrder = 14,
            step = 2,
        )

        val maxOpaque = plan.opaque.maxOf { it.second }
        val minField = plan.fields.minOf { it.second }
        val maxField = plan.fields.maxOf { it.second }
        val minTrans = plan.transparent.minOf { it.second }
        val maxTrans = plan.transparent.maxOf { it.second }
        val minMover = plan.movers.minOf { it.second }
        val maxMover = plan.movers.maxOf { it.second }

        assertEquals(2, plan.opaque.size)
        assertEquals(3, plan.fields.size)
        assertEquals(2, plan.transparent.size)
        assertEquals(2, plan.movers.size)
        assertNotNull(plan.shadowOrder)
        assertTrue(maxOpaque < minField)
        assertTrue(maxField < minTrans)
        assertTrue(maxTrans < minMover)
        assertTrue(maxMover < plan.shadowOrder!!)
    }

    @Test
    fun bloomWindowsIncreaseWithLayerDistance() {
        assertTrue(MeadowMount.bloomWindowFor(PaintLayer.SCULPTURE).first < MeadowMount.bloomWindowFor(PaintLayer.NEAR).first)
        assertTrue(MeadowMount.bloomWindowFor(PaintLayer.NEAR).first < MeadowMount.bloomWindowFor(PaintLayer.MIDDLE).first)
        assertTrue(MeadowMount.bloomWindowFor(PaintLayer.MIDDLE).first < MeadowMount.bloomWindowFor(PaintLayer.RIDGES).first)
    }

    @Test
    fun whatIsNearIsMountedFirstAndKeepsItsOrder() {
        val things = listOf("ridge" to PaintLayer.RIDGES, "grass" to PaintLayer.NEAR, "tree" to PaintLayer.MIDDLE, "subject" to PaintLayer.SCULPTURE, "flowers" to PaintLayer.NEAR)
        assertEquals(listOf("subject", "grass", "flowers", "tree", "ridge"), MeadowMount.nearestFirst(things) { it.second }.map { it.first })
    }
}
