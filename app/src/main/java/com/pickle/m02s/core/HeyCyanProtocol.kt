package com.pickle.m02s.core

/**
 * HeyCyan(JieLi/Oudmon) 안경의 0xBC 제어 프레임을 다루는 순수 코틀린 코드.
 *
 * 와이어 형식 (CyanBridge 문서/실측 로그 기준):
 *   BC | opcode(1) | len(2, little endian) | CRC16-MODBUS(payload)(2, little endian) | payload
 *   payload 가 비어 있으면 len=00 00, CRC 자리는 FF FF.
 *
 * Android 클래스에 의존하지 않으므로 JVM 단위 테스트로 검증한다(HeyCyanProtocolTest).
 */
object HeyCyanProtocol {

    const val HEADER = 0xBC

    const val CMD_CLOCK = 0x40       // 시계 맞춤
    const val CMD_CAMERA = 0x41      // 카메라/전송/촬영 (게이트 대상)
    const val CMD_AI = 0x45          // AI 인식 (게이트 대상)
    const val CMD_CAPABILITY = 0x47  // 능력 조회 (응답 payload[8] = 인증 요구 비트)
    const val CMD_BIND = 0x71        // 컨트롤러 바인드
    const val CMD_AUTH = 0x72        // 서버 티켓 제시

    /** 카메라 서브 커맨드. 모두 CMD_CAMERA(0x41) 프레임의 payload 첫 바이트들이다. */
    val PHOTO = byteArrayOf(0x02, 0x01, 0x01)
    val VIDEO_START = byteArrayOf(0x02, 0x01, 0x02)
    val VIDEO_STOP = byteArrayOf(0x02, 0x01, 0x03)
    val TRANSFER_MODE = byteArrayOf(0x02, 0x01, 0x04)
    val RECORD_START = byteArrayOf(0x02, 0x01, 0x08)
    val RECORD_STOP = byteArrayOf(0x02, 0x01, 0x0C)
    val MEDIA_COUNT = byteArrayOf(0x02, 0x04)

    /** AI 사진 + 썸네일 크기(0..6). 응답은 getPictureThumbnails 로 받는다. */
    fun thumbnailRequest(quality: Int): ByteArray {
        require(quality in 0..6) { "quality must be 0..6" }
        return byteArrayOf(0x02, 0x01, 0x06, quality.toByte(), quality.toByte(), 0x02)
    }

    /** P2P/Wi-Fi 상태 초기화. */
    val RESET_P2P = byteArrayOf(0x02, 0x01, 0x0F)

    /** 능력 응답 payload[8] 비트. M02S 후기형은 0xD0(0x80|0x40|0x10)으로 온다. */
    const val CAP_PRESENT = 0x80
    const val CAP_DEVICE_AUTH_REQUIRED = 0x40
    const val CAP_BIND_REQUIRED = 0x10

    /** 안경 상태 notify 의 loadData[6] 값. */
    enum class Notify(val code: Int) {
        AI_SHORTCUT(0x02),   // 앞 버튼 짧게: AI 사진 요청
        MIC_STARTED(0x03),   // 안경 마이크 발화 시작
        OTA(0x04),
        BATTERY(0x05),
        WIFI_IP(0x08),       // payload[7..10] = 안경 IPv4
        P2P_ERROR(0x09),
        PAUSE(0x0C),
        UNBIND(0x0D),
        STORAGE_FULL(0x0E),
        VOLUME(0x12);

        companion object {
            fun of(code: Int): Notify? = entries.firstOrNull { it.code == code }
        }
    }

    data class Frame(val opcode: Int, val payload: ByteArray) {
        override fun equals(other: Any?): Boolean =
            this === other || (other is Frame && opcode == other.opcode && payload.contentEquals(other.payload))

        override fun hashCode(): Int = 31 * opcode + payload.contentHashCode()
    }

    fun crc16Modbus(payload: ByteArray, from: Int = 0, to: Int = payload.size): Int {
        var crc = 0xFFFF
        for (i in from until to) {
            crc = crc xor (payload[i].toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 0x0001 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
            }
        }
        return crc and 0xFFFF
    }

    /** 0xBC 프레임을 만든다. */
    fun frame(opcode: Int, payload: ByteArray): ByteArray {
        val crc = if (payload.isEmpty()) 0xFFFF else crc16Modbus(payload)
        val out = ByteArray(6 + payload.size)
        out[0] = HEADER.toByte()
        out[1] = opcode.toByte()
        out[2] = (payload.size and 0xFF).toByte()
        out[3] = ((payload.size ushr 8) and 0xFF).toByte()
        out[4] = (crc and 0xFF).toByte()
        out[5] = ((crc ushr 8) and 0xFF).toByte()
        payload.copyInto(out, 6)
        return out
    }

    /** 프레임을 해석한다. 헤더/길이/CRC 가 맞지 않으면 null. */
    fun parse(bytes: ByteArray): Frame? {
        if (bytes.size < 6 || (bytes[0].toInt() and 0xFF) != HEADER) return null
        val opcode = bytes[1].toInt() and 0xFF
        val len = (bytes[2].toInt() and 0xFF) or ((bytes[3].toInt() and 0xFF) shl 8)
        if (bytes.size < 6 + len) return null
        val crc = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
        val payload = bytes.copyOfRange(6, 6 + len)
        val expected = if (payload.isEmpty()) 0xFFFF else crc16Modbus(payload)
        if (crc != expected) return null
        return Frame(opcode, payload)
    }

    // ---- 능력/바인드 해석 ---------------------------------------------------

    fun capabilityOf(payload: ByteArray): Int? = payload.getOrNull(8)?.toInt()?.and(0xFF)

    fun deviceAuthRequired(capability: Int): Boolean = capability and CAP_DEVICE_AUTH_REQUIRED != 0

    fun bindRequired(capability: Int): Boolean = capability and CAP_BIND_REQUIRED != 0

    /** gated 명령이 돌려주는 1바이트 거절(03). */
    fun isGateRefusal(payload: ByteArray): Boolean = payload.size == 1 && (payload[0].toInt() and 0xFF) == 0x03

    /** 서버 티켓 제시 응답(02 01)인지. */
    fun isAuthAccepted(payload: ByteArray): Boolean =
        payload.size >= 2 && (payload[0].toInt() and 0xFF) == 0x02 && (payload[1].toInt() and 0xFF) == 0x01

    fun notifyOf(loadData: ByteArray?): Notify? {
        val code = loadData?.getOrNull(6)?.toInt()?.and(0xFF) ?: return null
        return Notify.of(code)
    }

    /** WIFI_IP notify 에서 안경 IPv4 를 꺼낸다. */
    fun wifiIpOf(loadData: ByteArray): String? {
        if (loadData.size < 11) return null
        return listOf(7, 8, 9, 10).joinToString(".") { (loadData[it].toInt() and 0xFF).toString() }
    }

    /** BATTERY notify: [7] 잔량 %, [8] 충전 여부. */
    fun batteryOf(loadData: ByteArray): Pair<Int, Boolean>? {
        if (loadData.size < 9) return null
        return (loadData[7].toInt() and 0xFF) to (loadData[8].toInt() == 1)
    }
}
