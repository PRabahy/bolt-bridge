# Bolt Bridge

An Android app that reads a Chevy Bolt EV through a cheap Bluetooth OBD dongle and sends it to [Home Assistant](https://www.home-assistant.io/) as a device with its own sensors. It's made for automations and dashboards rather than track days.

<p>
<img src="docs/demo-driving.png" width="240" alt="Demo mode: driving, with live readings">
<img src="docs/demo-charging.png" width="240" alt="Demo mode: charging">
<img src="docs/setup.png" width="240" alt="Setup steps">
</p>

- **No middleman.** The phone talks straight to your Home Assistant. No account, ads or tracking.
- **Starts by itself** when your phone connects to the car's Bluetooth.
- **Only reads.** It never sends the car anything but read requests.
- **Looks after the 12V battery.** It stops soon after the car goes quiet, or if the 12V battery is low.

> **Early version.** It has been used with one car (a 2019 Bolt EV), one dongle and one phone. Reports from other cars and dongles are very welcome.

## What you need
- A Chevy Bolt EV. Other years and the Bolt EUV may work, but haven't been tried.
- An ELM327-style OBD dongle with **classic Bluetooth**. Bluetooth LE and Wi-Fi dongles don't work yet.
- Android 10 or newer.
- Home Assistant with an `https://` address that works away from home.

No car handy? Press **Try the demo** in the app.

## Install
1. Download the `.apk` from [Releases](https://github.com/PRabahy/bolt-bridge/releases) and open it on your phone.
2. Pair the dongle in the phone's Bluetooth settings (the PIN is usually 1234 or 0000).
3. Close any other app that uses the dongle, such as Torque. Only one can use it at a time.
4. In Bolt Bridge, connect **Home Assistant**, then choose your **OBD dongle**.
5. Choose your **Car's Bluetooth** so the app starts by itself.
6. Tap **Run in the background** and set the battery option to **Unrestricted**. On Samsung phones, also add the app to Settings > Battery > Background usage limits > Never sleeping apps.

## In Home Assistant
If you keep the name "Bolt", sensors appear as `sensor.bolt_…`, plus `binary_sensor.bolt_connected` and `binary_sensor.bolt_charging`. They cover battery level, power, temperatures, cell voltages and capacity, speed, heating and cooling, the 12V battery, charging, and distance, energy and efficiency for each trip.

Live values become unavailable when the car is off. Battery level, last charge and trip values stay.

There are also events for automations: `bolt_bridge_trip_started`, `bolt_bridge_trip_ended`, `bolt_bridge_charging_started` and `bolt_bridge_charging_stopped`.

```yaml
triggers:
  - trigger: event
    event_type: bolt_bridge_trip_ended
actions:
  - action: notify.notify
    data:
      message: >-
        {{ trigger.event.data.distance }} {{ trigger.event.data.distance_unit }},
        {{ trigger.event.data.energy_kwh }} kWh,
        battery {{ trigger.event.data.battery_end }}%
```

## Good to know
- Charging is only seen while the phone is in Bluetooth range of the car. The charging readings haven't been checked against a real charge yet.
- The app stops 10 minutes after the car goes quiet (20 if you didn't choose the car's Bluetooth), or if the 12V battery drops below 12.0 V.
- Home Assistant also creates a device tracker for the car. It stays unknown, because the app doesn't use location.
- To cut the app off, delete the car under Settings > Devices & services > Mobile App.

## Something not working?
Open an [issue](https://github.com/PRabahy/bolt-bridge/issues) with your car's year, your dongle, and the text from **Share log**. The log has no passwords or upload address, but issues are public, so read it first: it can show when you drove.

## Build
JDK 17 and Android SDK 36:

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Debug builds add a "Simulated car" to the dongle list, which does send to Home Assistant. For signed releases, create a `keystore.properties` file with `file`, `alias` and `password`.

## Privacy and licenses
[Privacy policy](PRIVACY.md). The code is under the [MIT license](LICENSE), except for the car formulas by [Sean Graham](https://allev.info/boltpids/), which are for non-commercial use only: see [NOTICE](NOTICE.md).

Unofficial. Not connected with Chevrolet, General Motors or Home Assistant.
