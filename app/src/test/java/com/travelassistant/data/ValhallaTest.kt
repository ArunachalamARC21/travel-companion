package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ValhallaTest {
    @Test
    fun aShapeSurvivesEncodingAndDecoding() {
        val line = listOf(GeoPoint(11.016828, 76.955801), GeoPoint(11.104104, 76.730252), GeoPoint(10.327, 76.955))
        assertEquals(line, ValhallaJson.decodeShape(ValhallaJson.encodeShape(line)))
    }

    @Test
    fun blankMatrixCellsStayBlank() {
        val reply = """{"sources_to_targets":[[{"distance":31.9,"time":5130},{"distance":null,"time":null}]]}"""
        val legs = ValhallaJson.parseMatrix(reply, 2)
        assertEquals(86, legs[0]!!.minutes)
        assertNull(legs[1])
    }
}
