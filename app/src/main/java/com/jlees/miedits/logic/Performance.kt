// Settings › Performance › High Performance (on by default): how much of the phone the heavy work may use. On, the photo
// tools run on the graphics chip where this phone's runs their models right (photo/Models.kt), and they, exports and
// photo drawing use every core: as fast as it goes. Off, they keep to two cores and the processor: slower, but the phone
// stays cooler and uses less battery.
package com.jlees.miedits.logic

object Performance {
    /** The setting, as it is now (kept in step by EditsViewModel). */
    @Volatile var high = true

    /** The cores heavy work may use at once. */
    val cores: Int get() = Runtime.getRuntime().availableProcessors().coerceAtLeast(1).let { if (high) it else minOf(it, 2) }
}
