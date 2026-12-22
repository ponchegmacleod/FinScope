package dev.finscope.core

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class OfficialTest {
    private val codes=setOf("PLN","USD","EUR","BYN")
    private val day=LocalDate.of(2025,1,15).day()
    @Test fun scale() {
        val series=OfficialRates.nbrbSeries("""[{"Cur_ID":452,"Cur_Abbreviation":"PLN","Cur_Scale":10,"Cur_DateStart":"2021-07-09T00:00:00","Cur_DateEnd":"2050-01-01T00:00:00"}]""",codes).single()
        val rows=OfficialRates.nbrb("""[{"Cur_ID":452,"Date":"2025-01-15T00:00:00","Cur_OfficialRate":8.3946}]""",codes,series)
        val current=OfficialRates.nbrb("""[{"Cur_ID":452,"Cur_Abbreviation":"PLN","Cur_Scale":10,"Date":"2025-01-15T00:00:00","Cur_OfficialRate":8.3946}]""",codes)
        assertEquals(rows,current)
        assertEquals(33998L,Rates(UserSettings(),rows).convert(40500,"PLN","BYN",day))
    }
    @Test fun tables() {
        val rows=OfficialRates.nbp("""[{"table":"A","no":"009/A/NBP/2025","effectiveDate":"2025-01-15","rates":[{"code":"USD","mid":4.1330}]}]""",codes)
        val ecb=OfficialRates.ecb("""<Envelope xmlns="urn:ecb"><Cube><Cube time="2025-01-15"><Cube currency="USD" rate="1.0600"/></Cube></Cube></Envelope>""".toByteArray(),codes,day,day)
        assertEquals(41330L,Rates(UserSettings(),rows).convert(10000,"USD","PLN",day))
        assertEquals(43810L,Rates(UserSettings(),rows+ecb).convert(10000,"EUR","PLN",day))
    }
}
