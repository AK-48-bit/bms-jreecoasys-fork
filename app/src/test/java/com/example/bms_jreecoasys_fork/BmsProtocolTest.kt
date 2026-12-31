package com.example.bms_jreecoasys_fork

import com.example.bms_jreecoasys_fork.ble.BmsProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * Кадр снят HCI-сниффером с родного приложения jreecosis (Zenfone 8).
 */
class BmsProtocolTest {

    private val pollFrame = BmsProtocol.hex(
        "3B 9D 20 01 41 44 00 04 14 00 00 00 B8 0B D8 08" +
            " 00 00 81 05 00 00 00 00 A0 0F 88 13 02 06 03 08" +
            " A4 0B B9 0A 01 02 A2 0A A4 0B B9 0A 2D 09 2B 09" +
            " 06 02 02 00 2D 09 2B 09 2D 09 2C 09 2B 09 2D 09" +
            " 00 05 10 00 00 00 00 45 40 00 1C"
    )

    @Test
    fun crcMatchesRealFrames() {
        assertEquals(0x1C, BmsProtocol.crc(pollFrame, pollFrame.size))
        assertEquals(0x59, BmsProtocol.crc(BmsProtocol.REQ_POLL, BmsProtocol.REQ_POLL.size))
        assertEquals(0x42, BmsProtocol.crc(BmsProtocol.REQ_INIT, BmsProtocol.REQ_INIT.size))
    }

    @Test
    fun parsesTelemetry() {
        val t = BmsProtocol.parsePoll(pollFrame)
        assertNotNull(t)
        t!!

        // напряжения ячеек, мВ
        assertEquals(listOf(2349, 2347, 2349, 2348, 2347, 2349), t.cellsMv)
        assertEquals(14089, t.sumMv)
        assertEquals(14090, t.packMv)     // 1409 × 10 мВ
        assertEquals(2349, t.cellMaxMv)
        assertEquals(2347, t.cellMinMv)
        assertEquals(2, t.deltaMv)

        // температуры: десятые доли Кельвина
        assertEquals(1.35, t.temp1C, 0.001)
        assertEquals(-0.95, t.temp2C, 0.001)
    }
}
