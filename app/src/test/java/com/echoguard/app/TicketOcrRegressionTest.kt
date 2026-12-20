package com.echoguard.app

import com.echoguard.app.ui.exifOrientationMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TicketOcrRegressionTest {
    @Test fun exifMatrixRestoresAllRotatedAndMirroredTicketOrientations() {
        // Apply the matrix to an asymmetric ticket with rows ABC / DEF.
        val expected = mapOf(
            2 to "CBA/FED",
            3 to "FED/CBA",
            4 to "DEF/ABC",
            5 to "AD/BE/CF",
            6 to "DA/EB/FC",
            7 to "FC/EB/DA",
            8 to "CF/BE/AD"
        )
        for ((orientation, upright) in expected) {
            val m = requireNotNull(exifOrientationMatrix(orientation))
            val rows = "ABCDEF".withIndex().groupBy { (i, _) -> m[3] * (i % 3) + m[4] * (i / 3) }
            val actual = rows.toSortedMap().values.joinToString("/") { row ->
                row.sortedBy { (i, _) -> m[0] * (i % 3) + m[1] * (i / 3) }.joinToString("") { it.value.toString() }
            }
            assertEquals("EXIF $orientation", upright, actual)
        }
    }

    @Test fun uprightMissingOrUnknownOrientationDoesNotRequireABitmapCopy() {
        for (orientation in listOf(null, 0, 1, 9)) assertNull(exifOrientationMatrix(orientation))
    }
}
