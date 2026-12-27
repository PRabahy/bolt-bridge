package dev.boltbridge.core

import kotlin.math.pow
import kotlin.math.roundToLong

/** Home Assistant's own units, so it never has to convert what we send. */
data class Units(val fahrenheit: Boolean, val miles: Boolean) {
    val temp get() = if (fahrenheit) "°F" else "°C"
    val speed get() = if (miles) "mph" else "km/h"
    val distance get() = if (miles) "mi" else "km"
    fun toTemp(c: Double) = if (fahrenheit) c * 9 / 5 + 32 else c
    fun toDistance(km: Double) = if (miles) km / 1.609344 else km
}

enum class Kind { PLAIN, TEMP, SPEED, DISTANCE, EFFICIENCY }

class Entity(
    val id: String, val name: String, val icon: String, private val unit: String? = null,
    val deviceClass: String? = null, val stateClass: String? = "measurement",
    private val decimals: Int = 0, private val kind: Kind = Kind.PLAIN,
    /** Still true once the car is off, so it stays visible. The rest become unavailable. */
    val keep: Boolean = false,
    val binary: Boolean = false, val diagnostic: Boolean = false,
) {
    fun unit(u: Units): String? = when (kind) {
        Kind.PLAIN -> unit
        Kind.TEMP -> u.temp
        Kind.SPEED -> u.speed
        Kind.DISTANCE -> u.distance
        Kind.EFFICIENCY -> "${u.distance}/kWh"
    }

    fun state(v: Double, u: Units): Any {
        val x = when (kind) {
            Kind.PLAIN -> v
            Kind.TEMP -> u.toTemp(v)
            else -> u.toDistance(v)
        }
        return round(x, decimals).let { if (decimals == 0) it.toLong() else it }
    }
}

fun round(v: Double, decimals: Int): Double = 10.0.pow(decimals).let { (v * it).roundToLong() / it }

object Entities {
    const val UNAVAILABLE = "unavailable"

    val status = Entity("status", "Status", "mdi:car-electric", stateClass = null, keep = true)
    val connected = Entity("connected", "Connected", "mdi:bluetooth", deviceClass = "connectivity", stateClass = null, keep = true, binary = true)
    val charging = Entity("charging", "Charging", "mdi:ev-station", deviceClass = "battery_charging", stateClass = null, binary = true)

    /** Ids match [dev.boltbridge.obd.BoltPids] keys, or a value the engine works out. */
    val numbers = listOf(
        Entity("level", "Battery level", "mdi:battery", "%", "battery", decimals = 0, keep = true),
        Entity("power", "Battery power", "mdi:flash", "kW", "power", decimals = 1),
        Entity("current", "Battery current", "mdi:current-dc", "A", "current", decimals = 1),
        Entity("voltage", "Battery voltage", "mdi:flash-triangle", "V", "voltage"),
        Entity("temp", "Battery temperature", "mdi:thermometer", deviceClass = "temperature", kind = Kind.TEMP),
        Entity("temp_max", "Battery warmest", "mdi:thermometer-high", deviceClass = "temperature", kind = Kind.TEMP),
        Entity("temp_min", "Battery coldest", "mdi:thermometer-low", deviceClass = "temperature", kind = Kind.TEMP),
        Entity("cell_max", "Highest cell voltage", "mdi:battery-high", "V", "voltage", decimals = 3),
        Entity("cell_min", "Lowest cell voltage", "mdi:battery-low", "V", "voltage", decimals = 3),
        Entity("capacity", "Battery capacity", "mdi:battery-heart-variant", "Ah", decimals = 1, keep = true),
        Entity("level_raw", "Battery level raw", "mdi:battery-unknown", "%", decimals = 1, keep = true, diagnostic = true),
        Entity("speed", "Speed", "mdi:speedometer", deviceClass = "speed", kind = Kind.SPEED),
        Entity("outside", "Outside temperature", "mdi:thermometer", deviceClass = "temperature", kind = Kind.TEMP),
        Entity("heater", "Cabin heater", "mdi:radiator", "W", "power"),
        Entity("aircon", "Air conditioning", "mdi:air-conditioner", "W", "power"),
        Entity("battery_heater", "Battery heater", "mdi:heat-wave", "W", "power"),
        Entity("aux_voltage", "12V battery", "mdi:car-battery", "V", "voltage", decimals = 1),
        Entity("charge_power", "Charging power", "mdi:ev-station", "kW", "power", decimals = 1),
        Entity("ac_voltage", "Charger voltage", "mdi:sine-wave", "V", "voltage"),
        Entity("ac_current", "Charger current", "mdi:current-ac", "A", "current", decimals = 1),
        Entity("last_charge", "Last charge", "mdi:battery-charging", "kWh", "energy", stateClass = null, decimals = 1, keep = true),
        Entity("charges", "Number of charges", "mdi:counter", stateClass = "total_increasing", keep = true),
        Entity("trip_distance", "Trip distance", "mdi:map-marker-distance", deviceClass = "distance", decimals = 1, kind = Kind.DISTANCE, keep = true),
        Entity("trip_energy", "Trip energy", "mdi:lightning-bolt", "kWh", "energy", stateClass = null, decimals = 2, keep = true),
        Entity("trip_recovered", "Trip energy recovered", "mdi:recycle", "kWh", "energy", stateClass = null, decimals = 2, keep = true),
        Entity("trip_efficiency", "Trip efficiency", "mdi:leaf", decimals = 1, kind = Kind.EFFICIENCY, keep = true),
        Entity("trip_minutes", "Trip duration", "mdi:timer-outline", "min", "duration", keep = true),
        Entity("gear_code", "Gear code", "mdi:car-shift-pattern", stateClass = null, diagnostic = true),
        Entity("charging_code", "Charging code", "mdi:ev-plug-type1", stateClass = null, diagnostic = true),
    )
    val all = listOf(status, connected, charging) + numbers
    val byId = all.associateBy { it.id }
}
