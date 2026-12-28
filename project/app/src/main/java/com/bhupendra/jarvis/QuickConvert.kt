package com.bhupendra.jarvis

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

object QuickConvert {
    private data class UnitDef(val family: String, val symbol: String, val factor: BigDecimal = BigDecimal.ONE)
    private val math = MathContext(12, RoundingMode.HALF_UP)
    private val maximum = BigDecimal("1000000000000000")
    private val units = HashMap<String, UnitDef>().apply {
        fun add(family: String, symbol: String, factor: String = "1", vararg names: String) {
            val unit = UnitDef(family, symbol, BigDecimal(factor))
            names.forEach { put(it, unit) }
        }
        add("length", "mm", "0.001", "mm", "millimeter", "millimeters", "millimetre", "millimetres")
        add("length", "cm", "0.01", "cm", "centimeter", "centimeters", "centimetre", "centimetres")
        add("length", "m", "1", "m", "meter", "meters", "metre", "metres")
        add("length", "km", "1000", "km", "kilometer", "kilometers", "kilometre", "kilometres")
        add("length", "in", "0.0254", "in", "inch", "inches")
        add("length", "ft", "0.3048", "ft", "foot", "feet")
        add("length", "yd", "0.9144", "yd", "yard", "yards")
        add("length", "mi", "1609.344", "mi", "mile", "miles")
        add("mass", "mg", "0.001", "mg", "milligram", "milligrams")
        add("mass", "g", "1", "g", "gram", "grams")
        add("mass", "kg", "1000", "kg", "kilogram", "kilograms")
        add("mass", "oz", "28.349523125", "oz", "ounce", "ounces")
        add("mass", "lb", "453.59237", "lb", "lbs", "pound", "pounds")
        add("volume", "ml", "0.001", "ml", "milliliter", "milliliters", "millilitre", "millilitres")
        add("volume", "l", "1", "l", "liter", "liters", "litre", "litres")
        add("volume", "cup", "0.2365882365", "cup", "cups")
        add("volume", "gal", "3.785411784", "gal", "gallon", "gallons")
        add("time", "ms", "0.001", "ms", "millisecond", "milliseconds")
        add("time", "s", "1", "s", "sec", "secs", "second", "seconds")
        add("time", "min", "60", "min", "mins", "minute", "minutes")
        add("time", "h", "3600", "h", "hr", "hrs", "hour", "hours")
        add("time", "day", "86400", "day", "days")
        add("data", "bit", "0.125", "bit", "bits")
        add("data", "B", "1", "byte", "bytes")
        add("data", "KB", "1000", "kb", "kilobyte", "kilobytes")
        add("data", "MB", "1000000", "mb", "megabyte", "megabytes")
        add("data", "GB", "1000000000", "gb", "gigabyte", "gigabytes")
        add("data", "TB", "1000000000000", "tb", "terabyte", "terabytes")
        add("data", "KiB", "1024", "kib")
        add("data", "MiB", "1048576", "mib")
        add("data", "GiB", "1073741824", "gib")
        add("temperature", "C", "1", "c", "celsius", "centigrade", "degree celsius", "degrees celsius")
        add("temperature", "F", "1", "f", "fahrenheit", "degree fahrenheit", "degrees fahrenheit")
        add("temperature", "K", "1", "k", "kelvin", "kelvins")
    }

    fun answer(raw: String): String? {
        if (raw.length > 100) return null
        var text = raw.lowercase().map { if (it in '\u0966'..'\u096F') ('0' + (it - '\u0966')) else it }.joinToString("")
            .replace(Regex("[,!?।]"), " ")
            .replace("°", "")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("(?<=\\d)(?=[a-z])"), " ")
            .trim()
        listOf("please convert ", "convert ", "change ", "what is ", "how much is ").forEach { prefix ->
            if (text.startsWith(prefix)) text = text.removePrefix(prefix)
        }
        val match = Regex("^(-?\\d+(?:\\.\\d+)?) ([a-z]+(?: [a-z]+)?) (?:to|into|in) ([a-z]+(?: [a-z]+)?)$").matchEntire(text)
            ?: return null
        val amount = try { BigDecimal(match.groupValues[1]) } catch (_: NumberFormatException) { return null }
        if (amount.abs() > maximum) return null
        val from = units[match.groupValues[2]] ?: return null
        val to = units[match.groupValues[3]] ?: return null
        if (from.family != to.family) return null
        val converted = if (from.family == "temperature") convertTemperature(amount, from.symbol, to.symbol) ?: return null
        else amount.multiply(from.factor, math).divide(to.factor, math)
        return "${amount.stripTrailingZeros().toPlainString()} ${from.symbol} = ${converted.stripTrailingZeros().toPlainString()} ${to.symbol}"
    }

    private fun convertTemperature(value: BigDecimal, from: String, to: String): BigDecimal? {
        val celsius = when (from) {
            "C" -> value
            "F" -> value.subtract(BigDecimal("32")).multiply(BigDecimal("5"), math).divide(BigDecimal("9"), math)
            "K" -> value.subtract(BigDecimal("273.15"))
            else -> return null
        }
        return when (to) {
            "C" -> celsius
            "F" -> celsius.multiply(BigDecimal("9"), math).divide(BigDecimal("5"), math).add(BigDecimal("32"), math)
            "K" -> celsius.add(BigDecimal("273.15"), math)
            else -> null
        }
    }
}
