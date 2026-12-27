# Credits and licenses

The MIT license in [LICENSE](LICENSE) covers this project's code, except for one file:

**[`BoltPids.kt`](app/src/main/java/dev/boltbridge/obd/BoltPids.kt)** holds car request codes and formulas adapted from [Bolt EV PIDs](https://allev.info/boltpids/) by Sean Graham, copyright 2020. That list is licensed under [CC BY-NC-SA 2.5 CA](https://creativecommons.org/licenses/by-nc-sa/2.5/ca/), so this file is too: keep the credit, don't use it commercially, and share changes to it under the same license. The changes made here are a rewrite in Kotlin, range checks that drop impossible values, and leaving out codes that read wrongly on a 2019 car.

In practice, the app as a whole can't be sold or used commercially unless those formulas are replaced or Sean Graham agrees.

The app includes the [Kotlin standard library](https://github.com/JetBrains/kotlin) (Apache License 2.0).

Bolt Bridge is unofficial. It isn't connected with, or endorsed by, Chevrolet, General Motors, Home Assistant or the Open Home Foundation. Their names are used only to say what the app works with.
