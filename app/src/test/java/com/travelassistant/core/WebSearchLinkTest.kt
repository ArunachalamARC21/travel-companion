package com.travelassistant.core

import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Test

class WebSearchLinkTest {
    private fun query(link: String) = URLDecoder.decode(link.substringAfter("q="), "UTF-8")

    @Test
    fun theSearchNamesTheTownsOfTheRoute() {
        assertEquals(
            "very famous places, food and shops on the road from Coimbatore to Coonoor",
            query(famousSearchLink("Coimbatore", "Coonoor")),
        )
        assertEquals("very famous places, food and shops on the road to Coonoor", query(famousSearchLink("", "Coonoor")))
    }
}
