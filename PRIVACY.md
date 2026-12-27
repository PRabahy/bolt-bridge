# Bolt Bridge privacy policy

Last updated: December 26, 2026

Bolt Bridge sends your car's readings from your phone straight to **your own Home Assistant**. The developer runs no server and receives nothing from the app.

## What the app sends, and where
Only to the Home Assistant address you type in, over an encrypted (https) connection:
- **Car readings**, such as battery level, power, temperatures, speed and charging.
- **Trip and charging events**: when they started and ended, distance, energy and battery level.
- **Setup details**: a random ID made up by the app, the car name you chose, "Chevrolet Bolt EV" and the app version.

The app doesn't read or send your location, contacts, phone number or the car's VIN. It has no ads, analytics or crash reporting.

## What stays on the phone
- Your Home Assistant address, and an upload address (webhook) that Home Assistant gives the app.
- The Bluetooth name and address of your dongle and, if you choose it, your car.
- Events that haven't been sent yet.
- A short log for finding problems. It leaves the phone only if you press **Share log** and choose where to send it.

You sign in on Home Assistant's own page, shown inside the app. The app doesn't read or keep your password, and it gives up its login token once setup is done. The phone's backup doesn't include any of this data.

## Permissions
- **Nearby devices (Bluetooth)**: to talk to the dongle and notice when the phone connects to the car.
- **Notifications**: to show that the app is reading the car.
- **Running in the background**: to keep reading during a drive with the screen off.

## Deleting your data
- **On the phone:** uninstall the app, or clear its storage in the phone's settings.
- **In Home Assistant:** delete the car under Settings > Devices & services > Mobile App. That also cuts the app off.

## Demo mode
The demo uses a pretend car inside the app. It sends nothing.

## Questions and changes
Ask at https://github.com/PRabahy/bolt-bridge/issues. Issues are public, so check a log before you post it. Changes to this policy are listed in this file's history.
