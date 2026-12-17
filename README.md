# Bluetooth Repair for Windows

I made this because the Bluetooth toggle on my Windows laptop would sometimes disappear for days. Getting my headphones back meant digging through Device Manager, messing with drivers, and restarting just to get back to what I was doing. I wanted one thing I could run the next time it happened, and I used Java because I wanted more practice with it.

## Run it when Bluetooth disappears

Double-click **Repair Bluetooth.exe** and approve the Windows administrator prompt. Bluetooth accessories may disconnect briefly. Your saved pairings stay in place.

The tool checks for a single USB Bluetooth radio on Windows 11. It rescans for missing hardware, enables a disabled radio, or restarts a detected one. It then checks the radio and starts the Bluetooth Support Service if needed. It stops if more than one USB radio is attached. If Windows still can't find the radio, a full shutdown may be needed.

## Build it in VS Code

Open this folder in VS Code. With a Windows JDK 17 or later on your `PATH`, run the following in PowerShell. The first check reads the live adapter status. The tests use simulated devices and never change Bluetooth settings.

```powershell
New-Item -ItemType Directory -Force build/classes, build/tests, build/input | Out-Null
javac --release 17 -d build/classes BluetoothRepair.java
java -cp build/classes BluetoothRepair --check
javac --release 17 -cp build/classes -d build/tests BluetoothRepairTest.java
java -cp 'build/classes;build/tests' BluetoothRepairTest
jar --create --file build/input/BluetoothRepair.jar --main-class BluetoothRepair -C build/classes .
jpackage --type app-image --name 'Repair Bluetooth' --input build/input --dest build/image --main-jar BluetoothRepair.jar --add-modules java.base --win-console
```

The executable is in `build/image/Repair Bluetooth`. Keep its `app` and `runtime` folders beside it. The packaged executable includes the Java runtime it needs. While developing, you can run `java -cp build/classes BluetoothRepair` to request a real repair.

The tool uses [Windows PnPUtil](https://learn.microsoft.com/en-us/windows-hardware/drivers/devtest/pnputil-command-syntax) and the built-in Bluetooth Support Service. It makes no network requests and leaves installed driver packages and paired devices in place.
