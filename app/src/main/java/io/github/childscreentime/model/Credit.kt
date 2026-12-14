package io.github.childscreentime.model

data class Credit(
    var minutes: Long,
    var fiveExtends: Long,
    var tenExtends: Long,
) {
    fun extend(extendMinutes: Long) {
        minutes += extendMinutes
    }

    fun expiresSoon(duration: Long): Boolean = 5 + duration >= minutes

    override fun toString(): String =
        "Credit(minutes $minutes, fiveExtends $fiveExtends, tenExtends $tenExtends)"

    fun asString(): String = "$minutes,$fiveExtends,$tenExtends"

    fun getCreditNoMoreThen(minutes: Long): Credit =
        if (minutes >= this.minutes) this else Credit(minutes.coerceAtLeast(0), 0, 0)

    companion object {
        @JvmField
        val DEFAULT_CREDIT = Credit(20, 1, 1)

        @JvmStatic
        fun fromString(value: String): Credit {
            val parts = value.split(",")
            require(parts.size == 3) { "Credit must contain minutes and two extension counts" }
            return Credit(parts[0].toLong(), parts[1].toLong(), parts[2].toLong())
        }
    }
}
