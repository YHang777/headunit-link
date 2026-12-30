# Headunit Link

A small Android app for the phone. While Android Auto is on the car screen, it sends two things to
[Open Headunit](https://github.com/YHang777/open-headunit) in the car:

- **the exact battery level**, shown as a number in Android Auto's bar
- **timed song lyrics**, found with the phone's own internet. The phone does the whole search and sends only the
  words, which keeps slow headunits fast

It uses the connection wireless Android Auto already has, so the headunit needs no internet and the phone
needs no hotspot.

<p>
  <img src="docs/light.png" width="270" alt="The app connected to the car, light theme">
  <img src="docs/dark.png" width="270" alt="The app connected to the car, dark theme">
</p>

## What you need

- A phone with Android 10 or newer
- [Open Headunit from this fork](https://github.com/YHang777/open-headunit), `4.2.3-musicbuffer8` or newer, on
  the headunit. Older versions of the fork work too, with more to do for the headunit. The original Open Headunit does not have the receiving side.
- Android Auto over Wi-Fi. Over a USB cable the headunit has no network route to the phone.

## Set up

1. Install the app and **open it once**. Android does not let a new app start by itself before that.
2. Newer phones say it was *built for an older version of Android*. That is [on purpose](#why-an-old-target-version);
   tap **OK**.
3. Tap **Allow** under *Battery limits*.
4. On Xiaomi, Black Shark, Oppo, Vivo, Huawei and similar phones, also turn on **Autostart** for the app.
5. On the headunit, turn on **Lyrics** in Open Headunit's settings. The battery number is on already.

After that there is nothing to open. The app starts when Android Auto connects and stops when it ends. In between
it is closed and uses no battery.

## Something is missing?

Open the app while Android Auto is connected and look at the first card:

| It says | Meaning |
|---|---|
| Connected to the car | The link works. A song without lyrics has no timed lyrics on LRCLIB, NetEase or Kugou |
| Waiting for the car | Open Headunit has not connected. Check its version, and that Lyrics or the battery number is on |
| Not running | Android Auto is not connected, or the phone blocked the start: see steps 3 and 4 |
| Could not start | Another app uses port 5291 |

## Privacy

- Each song's title and artist are sent to [lrclib.net](https://lrclib.net) to find lyrics and, if it has none,
  to NetEase Cloud Music (music.163.com) and Kugou (kugou.com).
- The battery level and the lyrics go to the headunit only.
- There are no accounts, ads or statistics, and nothing is stored except the on/off switch.
- The app answers only devices on the local network, and only while Android Auto is running. The link itself is not
  encrypted and has no password.

## How it works

Android Auto announces that it connected with the broadcast
`androidx.car.app.connection.action.CAR_CONNECTION_UPDATED`. The app then asks Android Auto for its state and, if it
is on a car screen, listens on TCP port **5291**. Open Headunit connects to the phone there. Both sides send one JSON
object per line:

```
phone → car   {"battery":84}
car → phone   {"id":1,"search":"now","title":"Yellow","artist":"Coldplay","seconds":266}
phone → car   {"id":1,"found":true,"words":"[00:33.20]…"}
```

The battery level is sent on connecting, on every change, and once a minute. The phone does the
whole search, as headunits are slow. `found` is false when no site has the song; `error` means the sites could not be
reached and can be asked again. For older versions of Open Headunit the phone also fetches single pages, from the
lyrics sites only.

### Why an old target version

The app targets Android 7.1 (API 25). For apps that target Android 8 or newer, Android no longer delivers that broadcast
while they are closed. They would have to run all the time to notice Android Auto. **Do not raise `targetSdk`**
without another way to start. It also means the app cannot be published on Google Play.

## Build

Needs JDK 17 or newer and the Android SDK (platform 36).

```
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

For a signed release build, put a `key.properties` with `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in
the project folder and run `./gradlew :app:assembleRelease`. The file is ignored by git.

## Tested

- Android 11 (Black Shark) with a real Android Auto session and Open Headunit on an emulated headunit
- Android 16 and 17 emulators, with Android Auto's broadcast simulated
