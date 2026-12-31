package com.example.bms_jreecoasys_fork.ble

/**
 * Протокол BMS jreecosis (снят HCI-сниффером с родного приложения на Zenfone 8, Android 13).
 *
 * Транспорт — BLE, сервис 00002770-08c2-11e1-9073-0e8ac72e1001:
 *   write (without response) → …e0001
 *   notify                   → …e0002
 *
 * Запрос: [3A 9D] [cmd 2 байта] [echo] [00] [crc]
 * Ответ:  [3B 9D] [cmd 2 байта] [echo] [len 2 байта LE] <данные> [crc]
 *
 * CRC = (сумма всех байт кадра перед crc + 0x20) & 0xFF  (проверено на 626 пакетах).
 */
object BmsProtocol {

    /** Инициализация (шлётся один раз после подписки на notify). */
    val REQ_INIT: ByteArray = hex("3A9DF0015A0042")

    /** Опрос телеметрии (шлётся периодически). */
    val REQ_POLL: ByteArray = hex("3A9D2001410059")

    private const val HEADER_REQ = 0x9D3A
    private const val HEADER_RSP = 0x9D3B

    /** Длина заголовка ответа до поля данных: 3B 9D 20 01 41 44 00 → 7 байт. */
    private const val RSP_HEADER_LEN = 7

    /** Сколько ячеек в пакете. */
    const val CELL_COUNT = 6

    // --- смещения внутри кадра ответа ---
    private const val OFF_PACK_MV10 = 0x12    // uint16 LE, единицы 10 мВ
    private const val OFF_TEMP1_K10 = 0x22    // uint16 LE, десятые доли Кельвина (2745 = 274.5 K = +1.35 °C)
    private const val OFF_TEMP2_K10 = 0x26    // uint16 LE, то же
    private const val OFF_TEMP3_K10 = 0x2A    // uint16 LE, дубль temp1
    private const val OFF_CELL_MAX = 0x2C     // uint16 LE, мВ
    private const val OFF_CELL_MIN = 0x2E     // uint16 LE, мВ
    private const val OFF_CELLS = 0x34        // 6 × uint16 LE, мВ

    /** Разобранный пакет телеметрии. */
    data class Telemetry(
        val packMv: Int,
        val cellsMv: List<Int>,
        val cellMaxMv: Int,
        val cellMinMv: Int,
        val temp1C: Double,
        val temp2C: Double,
    ) {
        val sumMv: Int get() = cellsMv.sum()
        val deltaMv: Int get() = cellMaxMv - cellMinMv
    }

    // ------------------------------------------------------------- утилиты

    fun hex(s: String): ByteArray {
        val clean = s.filter { !it.isWhitespace() }
        require(clean.length % 2 == 0) { "hex должен иметь чётную длину" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }

    /** Контрольная сумма: сумма всех байт кадра без crc плюс 0x20. */
    fun crc(bytes: ByteArray, len: Int): Int {
        var sum = 0
        for (i in 0 until len - 1) sum += bytes[i].toInt() and 0xFF
        return (sum + 0x20) and 0xFF
    }

    private fun u16(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)

    /** Температура приходит в десятых долях Кельвина: 2745 → 274.5 K → +1.35 °C. */
    private fun tempCelsius(raw: Int): Double = raw / 10.0 - 273.15

    // --------------------------------------------------------------- разбор

    /**
     * Ищет в буфере ответ на опрос (cmd 0x20 0x01) и разбирает его.
     * Возвращает null, если кадр ещё не полный или не прошёл проверку.
     */
    fun parsePoll(buf: ByteArray): Telemetry? {
        var i = 0
        while (i + RSP_HEADER_LEN <= buf.size) {
            val hdr = u16(buf, i)
            if (hdr != HEADER_RSP) { i++; continue }

            if ((buf[i + 2].toInt() and 0xFF) != 0x20 || (buf[i + 3].toInt() and 0xFF) != 0x01) {
                i++
                continue
            }

            val payloadLen = u16(buf, i + 5)
            val total = RSP_HEADER_LEN + payloadLen
            if (total <= RSP_HEADER_LEN || i + total > buf.size) return null

            if (crc(buf.copyOfRange(i, i + total), total) != (buf[i + total - 1].toInt() and 0xFF)) {
                i++
                continue
            }

            val frame = buf.copyOfRange(i, i + total)

            val cells = (0 until CELL_COUNT).map { k -> u16(frame, OFF_CELLS + k * 2) }
            if (cells.any { it !in 1000..4500 }) return null

            return Telemetry(
                packMv = u16(frame, OFF_PACK_MV10) * 10,
                cellsMv = cells,
                cellMaxMv = u16(frame, OFF_CELL_MAX),
                cellMinMv = u16(frame, OFF_CELL_MIN),
                temp1C = tempCelsius(u16(frame, OFF_TEMP1_K10)),
                temp2C = tempCelsius(u16(frame, OFF_TEMP2_K10)),
            )
        }
        return null
    }
}
