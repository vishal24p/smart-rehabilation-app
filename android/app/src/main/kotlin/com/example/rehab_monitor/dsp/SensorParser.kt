package com.example.rehab_monitor.dsp

class SensorParser(
    val scaleConfirmed: Boolean = false,
    processor: RehabSessionEngine? = null
) {
    var processor: RehabSessionEngine = processor ?: RehabSessionEngine()

    companion object {
        val HEADER = listOf(
            "time_us", "thigh_ax", "thigh_ay", "thigh_az",
            "thigh_gx", "thigh_gy", "thigh_gz",
            "shin_ax", "shin_ay", "shin_az", "shin_gx", "shin_gy", "shin_gz", "fsr"
        )
        val DUAL_HEADER = HEADER + listOf("fsr_left")
        val THIGH_HEADER = HEADER.subList(0, 7) + listOf("fsr_left", "fsr_right")
        val NAMED_DUAL_HEADER = HEADER.subList(0, 13) + listOf("fsr_left", "fsr_right")

        const val ACCEL_DIVISOR = 16384.0
        const val GYRO_DIVISOR = 131.0
        const val MAX_FRAME_BYTES = 512

        private val INT_REGEX = Regex("""^[+-]?[0-9]+$""")
        private val IDENTIFIER_REGEX = Regex("""^[a-zA-Z_][a-zA-Z0-9_]*$""")
        private val KNOWN_HEADER_TOKENS = (NAMED_DUAL_HEADER + HEADER).toSet()
    }

    init {
        if (processor != null) {
            this.processor.interruptMap("New sensor connection; repeat calibration.")
        }
    }

    var headerReceived: Boolean = false
    var header: List<String> = HEADER
    var lastTimestamp: Long? = null

    private fun invalidFrame(reason: String): String? {
        val gait = processor?.gait
        if (gait != null && gait.state in listOf("forefoot_unloaded", "forefoot_loaded", "standing", "recording", "active")) {
            gait.interrupt("$reason; repeat gait calibration.")
        }
        return null
    }

    fun processLine(line: String): String? {
        val cleanLine = line.trimEnd('\r', '\n')
        if (cleanLine.toByteArray(Charsets.UTF_8).size > MAX_FRAME_BYTES) {
            return invalidFrame("Gait sensor frame exceeds the supported length")
        }

        val fields = cleanLine.split(",").map { it.trim() }

        if (fields in listOf(HEADER, DUAL_HEADER, THIGH_HEADER, NAMED_DUAL_HEADER)) {
            if (headerReceived) {
                processor?.interruptMap("Repeated sensor header; repeat calibration.")
            }
            headerReceived = true
            header = fields
            lastTimestamp = null
            return null
        }

        val isFirstFieldInteger = fields.isNotEmpty() && INT_REGEX.matches(fields[0])
        val anyKnownField = fields.any { it in KNOWN_HEADER_TOKENS }
        val allIdentifiers = fields.isNotEmpty() && fields.all { IDENTIFIER_REGEX.matches(it) }

        if ((!isFirstFieldInteger && anyKnownField) || (fields.size in listOf(9, 14, 15) && allIdentifiers)) {
            headerReceived = false
            processor?.interruptMap("Unsupported sensor CSV header; check the device stream.")
            throw IllegalArgumentException("Unsupported sensor CSV header")
        }

        if (!headerReceived) {
            return null
        }

        if (fields.size != header.size) {
            return invalidFrame("Gait frame has missing or unexpected channels")
        }

        if (fields.any { !INT_REGEX.matches(it) }) {
            return invalidFrame("Gait frame contains a non-integer sensor value")
        }

        val values = fields.map {
            it.toLongOrNull() ?: return invalidFrame("Gait frame contains an invalid sensor value")
        }

        val thighOnly = header == THIGH_HEADER
        val motionEnd = if (thighOnly) 7 else 13
        val namedHeels = header == THIGH_HEADER || header == NAMED_DUAL_HEADER
        val timestamp = values[0]
        val fsr = if (namedHeels) values[motionEnd + 1].toInt() else values[motionEnd].toInt()

        if (timestamp !in 0..0xFFFFFFFFL || values.subList(motionEnd, values.size).any { it !in 0..4095 }) {
            return invalidFrame("Gait timestamp or heel reading is out of range")
        }

        if (values.subList(1, motionEnd).any { it !in -32768..32767 }) {
            return invalidFrame("Gait IMU reading is out of range")
        }

        if (lastTimestamp != null && timestamp == lastTimestamp) {
            return null
        }

        val restart = lastTimestamp != null && timestamp < lastTimestamp!!
        lastTimestamp = timestamp

        val sample = LinkedHashMap<String, Any?>()
        sample["type"] = "sample"
        sample["time_us"] = timestamp
        sample["restart"] = restart
        if (scaleConfirmed) {
            sample["thigh_accel"] = listOf(values[1] / ACCEL_DIVISOR, values[2] / ACCEL_DIVISOR, values[3] / ACCEL_DIVISOR)
            sample["thigh_gyro"] = listOf(values[4] / GYRO_DIVISOR, values[5] / GYRO_DIVISOR, values[6] / GYRO_DIVISOR)
            sample["shin_accel"] = if (thighOnly) null else listOf(values[7] / ACCEL_DIVISOR, values[8] / ACCEL_DIVISOR, values[9] / ACCEL_DIVISOR)
            sample["shin_gyro"] = if (thighOnly) null else listOf(values[10] / GYRO_DIVISOR, values[11] / GYRO_DIVISOR, values[12] / GYRO_DIVISOR)
        } else {
            sample["thigh_accel"] = listOf(values[1], values[2], values[3])
            sample["thigh_gyro"] = listOf(values[4], values[5], values[6])
            sample["shin_accel"] = if (thighOnly) null else listOf(values[7], values[8], values[9])
            sample["shin_gyro"] = if (thighOnly) null else listOf(values[10], values[11], values[12])
        }
        sample["fsr"] = fsr
        sample["scaled"] = scaleConfirmed

        if (namedHeels && values.subList(1, 7).all { it == 0L }) {
            sample["thigh_accel"] = null
            sample["thigh_gyro"] = null
        }
        if (header == NAMED_DUAL_HEADER && values.subList(7, 13).all { it == 0L }) {
            sample["shin_accel"] = null
            sample["shin_gyro"] = null
        }

        if (namedHeels) {
            sample["fsr_left"] = values[motionEnd].toInt()
        } else if (header == DUAL_HEADER) {
            sample["fsr_left"] = values[14].toInt()
        }

        if (sample.containsKey("fsr_left")) {
            val r = sample["fsr"]
            val l = sample["fsr_left"]
            sample["fsr"] = l
            sample["fsr_left"] = r
        }

        sample["analytics"] = processor.process(sample)
        return DspMath.toJson(sample)
    }
}
