package app.everkit.core

/** [factor] turns one of this unit into the group's base unit. [offset] is added before scaling, for temperature. */
data class MeasureUnit(val id: String, val name: String, val symbol: String, val factor: Double, val offset: Double = 0.0, /** Smaller is more, as in litres per 100 km. */ val inverse: Boolean = false)
data class UnitGroup(val id: String, val name: String, val units: List<MeasureUnit>, val note: String? = null, /** Lowest value there can be, in the base unit. */ val least: Double? = null) {
    fun unit(id: String) = units.first { it.id == id }
}

/**
 * Conversions. Inch, pound, gallons, standard gravity and the rest of the defined units are exact, and the others are worked out from them,
 * so nothing here is a rounded factor. Checked against NIST Special Publication 811, Appendix B.8 and B.9.
 */
object Units {
    private const val IN = 0.0254
    private const val LB = 0.45359237
    private const val G = 9.80665
    private const val LBF = LB * G
    private const val GAL = 231 * IN * IN * IN // US gallon, 231 cubic inches
    private const val IMP = 0.00454609
    private const val MILE = 63360 * IN
    private fun u(id: String, name: String, symbol: String, factor: Double) = MeasureUnit(id, name, symbol, factor)

    val groups = listOf(
        UnitGroup("length", "Length", listOf(u("mm", "Millimetres", "mm", 1e-3), u("cm", "Centimetres", "cm", 1e-2), u("m", "Metres", "m", 1.0), u("km", "Kilometres", "km", 1e3), u("um", "Micrometres", "µm", 1e-6),
            u("in", "Inches", "in", IN), u("thou", "Thousandths of an inch", "thou", IN / 1000), u("ft", "Feet", "ft", 12 * IN), u("yd", "Yards", "yd", 36 * IN), u("mi", "Miles", "mi", MILE), u("nmi", "Nautical miles", "nmi", 1852.0))),
        UnitGroup("area", "Area", listOf(u("cm2", "Square centimetres", "cm²", 1e-4), u("m2", "Square metres", "m²", 1.0), u("ha", "Hectares", "ha", 1e4), u("km2", "Square kilometres", "km²", 1e6), u("mm2", "Square millimetres", "mm²", 1e-6),
            u("in2", "Square inches", "in²", IN * IN), u("ft2", "Square feet", "ft²", 144 * IN * IN), u("ac", "Acres", "ac", 43560 * 144 * IN * IN), u("mi2", "Square miles", "mi²", MILE * MILE))),
        UnitGroup("volume", "Volume", listOf(u("ml", "Millilitres", "mL", 1e-6), u("l", "Litres", "L", 1e-3), u("m3", "Cubic metres", "m³", 1.0), u("cm3", "Cubic centimetres", "cm³", 1e-6),
            u("galuk", "Gallons, imperial", "gal (UK)", IMP), u("ptuk", "Pints, imperial", "pt (UK)", IMP / 8), u("flozuk", "Fluid ounces, imperial", "fl oz (UK)", IMP / 160),
            u("galus", "Gallons, US", "gal (US)", GAL), u("ptus", "Pints, US", "pt (US)", GAL / 8), u("flozus", "Fluid ounces, US", "fl oz (US)", GAL / 128),
            u("in3", "Cubic inches", "in³", IN * IN * IN), u("ft3", "Cubic feet", "ft³", 1728 * IN * IN * IN)), "An imperial gallon is about 20% bigger than a US gallon. Cup and spoon sizes differ between countries, so they are not listed."),
        UnitGroup("mass", "Weight", listOf(u("mg", "Milligrams", "mg", 1e-6), u("g", "Grams", "g", 1e-3), u("kg", "Kilograms", "kg", 1.0), u("t", "Tonnes", "t", 1e3),
            u("oz", "Ounces", "oz", LB / 16), u("lb", "Pounds", "lb", LB), u("st", "Stone", "st", 14 * LB), u("tonus", "Tons, US (short)", "ton (US)", 2000 * LB), u("tonuk", "Tons, imperial (long)", "ton (UK)", 2240 * LB)), least = 0.0),
        UnitGroup("temperature", "Temperature", listOf(MeasureUnit("c", "Celsius", "°C", 1.0, 273.15), MeasureUnit("f", "Fahrenheit", "°F", 5.0 / 9, 459.67), MeasureUnit("k", "Kelvin", "K", 1.0)), "These are readings, not differences. A change of 1 °C is a change of 1.8 °F.", 0.0),
        UnitGroup("pressure", "Pressure", listOf(u("kpa", "Kilopascals", "kPa", 1e3), u("psi", "Pounds per square inch", "psi", LBF / (IN * IN)), u("bar", "Bar", "bar", 1e5), u("pa", "Pascals", "Pa", 1.0), u("hpa", "Hectopascals", "hPa", 100.0), u("mpa", "Megapascals", "MPa", 1e6), u("atm", "Atmospheres", "atm", 101325.0))),
        UnitGroup("force", "Force", listOf(u("n", "Newtons", "N", 1.0), u("kn", "Kilonewtons", "kN", 1e3), u("kgf", "Kilograms-force", "kgf", G), u("lbf", "Pounds-force", "lbf", LBF))),
        UnitGroup("torque", "Torque", listOf(u("nm", "Newton metres", "N·m", 1.0), u("lbft", "Pound-feet", "lb·ft", LBF * 12 * IN), u("lbin", "Pound-inches", "lb·in", LBF * IN), u("kgcm", "Kilogram-force centimetres", "kgf·cm", G / 100))),
        UnitGroup("energy", "Energy", listOf(u("j", "Joules", "J", 1.0), u("kj", "Kilojoules", "kJ", 1e3), u("mj", "Megajoules", "MJ", 1e6), u("wh", "Watt hours", "Wh", 3600.0), u("kwh", "Kilowatt hours", "kWh", 3.6e6),
            u("kcal", "Food calories", "kcal", 4184.0), u("btu", "British thermal units", "Btu", 4.1868 * LB * 1000 * 5 / 9), u("ftlb", "Foot-pounds", "ft·lb", LBF * 12 * IN))),
        UnitGroup("power", "Power", listOf(u("w", "Watts", "W", 1.0), u("kw", "Kilowatts", "kW", 1e3), u("hp", "Horsepower", "hp", 550 * LBF * 12 * IN), u("ps", "Metric horsepower", "PS", 75 * G)), "Horsepower here is the mechanical one, 550 foot-pounds a second."),
        UnitGroup("speed", "Speed", listOf(u("kmh", "Kilometres an hour", "km/h", 1 / 3.6), u("ms", "Metres a second", "m/s", 1.0), u("mph", "Miles an hour", "mph", MILE / 3600), u("kt", "Knots", "kn", 1852 / 3600.0), u("fts", "Feet a second", "ft/s", 12 * IN))),
        UnitGroup("fuel", "Fuel use", listOf(MeasureUnit("l100", "Litres per 100 km", "L/100 km", 100.0, inverse = true), u("kml", "Kilometres a litre", "km/L", 1.0), u("mpguk", "Miles a gallon, imperial", "mpg (UK)", MILE / 1000 / (IMP * 1000)), u("mpgus", "Miles a gallon, US", "mpg (US)", MILE / 1000 / (GAL * 1000))), least = 0.0),
        UnitGroup("angle", "Angle", listOf(u("deg", "Degrees", "°", Math.PI / 180), u("rad", "Radians", "rad", 1.0), u("turn", "Turns", "turns", 2 * Math.PI))),
        UnitGroup("time", "Time", listOf(u("s", "Seconds", "s", 1.0), u("min", "Minutes", "min", 60.0), u("h", "Hours", "h", 3600.0), u("d", "Days", "days", 86400.0), u("wk", "Weeks", "weeks", 604800.0), u("msec", "Milliseconds", "ms", 1e-3))),
        UnitGroup("data", "Data size", listOf(u("byte", "Bytes", "B", 1.0), u("kb", "Kilobytes", "kB", 1e3), u("mb", "Megabytes", "MB", 1e6), u("gb", "Gigabytes", "GB", 1e9), u("tb", "Terabytes", "TB", 1e12),
            u("kib", "Kibibytes", "KiB", 1024.0), u("mib", "Mebibytes", "MiB", 1048576.0), u("gib", "Gibibytes", "GiB", 1073741824.0), u("tib", "Tebibytes", "TiB", 1099511627776.0), u("bit", "Bits", "bits", 0.125)), "Windows writes GB but means GiB."),
        UnitGroup("rate", "Data speed", listOf(u("mbps", "Megabits a second", "Mbit/s", 1e6), u("gbps", "Gigabits a second", "Gbit/s", 1e9), u("kbps", "Kilobits a second", "kbit/s", 1e3), u("mbs", "Megabytes a second", "MB/s", 8e6), u("mibs", "Mebibytes a second", "MiB/s", 8 * 1048576.0)), "Internet plans are sold in megabits. Downloads are usually shown in megabytes, which are 8 times bigger."),
    )
    fun group(id: String) = groups.first { it.id == id }

    /** Throws [ExpressionError] if there is no such amount, as below absolute zero. */
    fun convert(g: UnitGroup, value: Double, from: MeasureUnit, to: MeasureUnit): Double {
        if (from == to) return value
        val base = if (from.inverse) from.factor / value else (value + from.offset) * from.factor
        // A hair of leeway, because -273.15 °C cannot be stored exactly.
        if (g.least != null && base < g.least - 1e-9) throw ExpressionError(if (g.id == "temperature") "That is below absolute zero." else "That cannot be less than zero.")
        val out = if (to.inverse) to.factor / base else base / to.factor - to.offset
        if (!out.isFinite()) throw ExpressionError("There is no answer for this value.")
        return out
    }
}
