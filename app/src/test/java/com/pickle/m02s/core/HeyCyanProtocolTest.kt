package com.pickle.m02s.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeyCyanProtocolTest {

    @Test
    fun `crc16 modbus check vector`() {
        // CRC-16/MODBUS 의 표준 체크값("123456789" -> 0x4B37)
        assertEquals(0x4B37, HeyCyanProtocol.crc16Modbus("123456789".toByteArray()))
    }

    @Test
    fun `photo frame matches the vendor sample`() {
        // 벤더 SDK 문서/실측 로그와 같은 BC 41 03 00 <crc> 02 01 01
        val f = HeyCyanProtocol.frame(HeyCyanProtocol.CMD_CAMERA, HeyCyanProtocol.PHOTO)
        assertEquals(9, f.size)
        assertEquals(0xBC, f[0].toInt() and 0xFF)
        assertEquals(0x41, f[1].toInt() and 0xFF)
        assertEquals(3, f[2].toInt())
        assertEquals(0, f[3].toInt())
        val crc = (f[4].toInt() and 0xFF) or ((f[5].toInt() and 0xFF) shl 8)
        assertEquals(HeyCyanProtocol.crc16Modbus(HeyCyanProtocol.PHOTO), crc)
    }

    @Test
    fun `empty payload frame uses ffff crc`() {
        val f = HeyCyanProtocol.frame(0x7F, ByteArray(0))
        assertEquals(0xFF, f[4].toInt() and 0xFF)
        assertEquals(0xFF, f[5].toInt() and 0xFF)
    }

    @Test
    fun `capability byte and gate flags`() {
        // 행님 M02S 실측 응답: 01 09 01 00 80 00 00 00 d0 ...
        val payload = byteArrayOf(0x01, 0x09, 0x01, 0x00, 0x80.toByte(), 0x00, 0x00, 0x00, 0xd0.toByte(), 0x00)
        val cap = HeyCyanProtocol.capabilityOf(payload)!!
        assertEquals(0xD0, cap)
        assertTrue(HeyCyanProtocol.deviceAuthRequired(cap))
        assertTrue(HeyCyanProtocol.bindRequired(cap))
    }

    @Test
    fun `units without a gate report nothing required`() {
        val payload = ByteArray(16).also { it[8] = 0x00 }
        val cap = HeyCyanProtocol.capabilityOf(payload)!!
        assertFalse(HeyCyanProtocol.deviceAuthRequired(cap))
        assertFalse(HeyCyanProtocol.bindRequired(cap))
        assertNull(HeyCyanProtocol.capabilityOf(ByteArray(8)))
    }

    @Test
    fun `round trip parse`() {
        val frame = HeyCyanProtocol.frame(HeyCyanProtocol.CMD_CAPABILITY, byteArrayOf(0x01, 0x00))
        val parsed = HeyCyanProtocol.parse(frame)!!
        assertEquals(0x47, parsed.opcode)
        assertTrue(parsed.payload.contentEquals(byteArrayOf(0x01, 0x00)))
    }

    @Test
    fun `broken crc is rejected`() {
        val frame = HeyCyanProtocol.frame(HeyCyanProtocol.CMD_CAMERA, HeyCyanProtocol.PHOTO)
        frame[4] = (frame[4] + 1).toByte()
        assertNull(HeyCyanProtocol.parse(frame))
    }

    @Test
    fun `gate refusal and auth accepted`() {
        assertTrue(HeyCyanProtocol.isGateRefusal(byteArrayOf(0x03)))
        assertFalse(HeyCyanProtocol.isGateRefusal(byteArrayOf(0x02, 0x01)))
        assertTrue(HeyCyanProtocol.isAuthAccepted(byteArrayOf(0x02, 0x01)))
    }

    @Test
    fun `notify battery and wifi ip`() {
        val load = ByteArray(12)
        load[6] = 0x05
        load[7] = 80
        load[8] = 1
        assertEquals(HeyCyanProtocol.Notify.BATTERY, HeyCyanProtocol.notifyOf(load))
        assertEquals(80 to true, HeyCyanProtocol.batteryOf(load))

        val ip = ByteArray(12)
        ip[6] = 0x08
        ip[7] = 192.toByte(); ip[8] = 168.toByte(); ip[9] = 49; ip[10] = 1
        assertEquals(HeyCyanProtocol.Notify.WIFI_IP, HeyCyanProtocol.notifyOf(ip))
        assertEquals("192.168.49.1", HeyCyanProtocol.wifiIpOf(ip))
    }
}
