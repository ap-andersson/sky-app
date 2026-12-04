package se.andynet.skyapp.data.adsb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OperatorsTest {
    private val ops = Operators.parse(
        """{"SAS":{"n":"Scandinavian Airlines System","c":"Sweden","r":"SCANDINAVIAN"},
            "SVF":{"n":"Swedish Armed Forces","c":"Sweden","r":""},"BAD":"x"}"""
    )

    @Test fun parses() {
        assertEquals(2, ops.size)
        assertEquals(Operator("Scandinavian Airlines System", "Sweden", "SCANDINAVIAN"), ops["SAS"])
        assertNull(ops["SVF"]!!.radioCallsign)
    }

    @Test fun looksUpLikeTar1090() {
        assertEquals("Scandinavian Airlines System", Operators.lookup(ops, "SAS1234", null, "A3")?.name)
        assertEquals("Swedish Armed Forces", Operators.lookup(ops, "SVF 612", null, null)?.name)
        assertNull(Operators.lookup(ops, "SASXY", null, null)) // four letters: a registration-style callsign
        assertNull(Operators.lookup(ops, "SAS", null, null)) // too short
        assertNull(Operators.lookup(ops, "SAS1234", null, "C1")) // ground vehicle
        assertNull(Operators.lookup(ops, "SAS123", "SAS-123", null)) // the registration itself
        assertNull(Operators.lookup(ops, "NAX55", null, null)) // not in the list
        assertNull(Operators.lookup(ops, null, null, null))
    }

    @Test fun findsTheDatabaseFolder() {
        assertEquals("db-3.14.1727", Operators.databaseFolder("""<script>let databaseFolder = "db-3.14.1727";</script>"""))
        assertNull(Operators.databaseFolder("<html></html>"))
        assertEquals("db-3.14.1727", Operators.folderFromVersion("""{ "tar1090Version": "3.14.1825_dirty", "databaseVersion": "3.14.1727" }"""))
        assertNull(Operators.folderFromVersion("""{"databaseVersion": "../x"}"""))
        assertNull(Operators.folderFromVersion("not json"))
    }
}
