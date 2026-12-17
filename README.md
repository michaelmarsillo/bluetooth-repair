# Bluetooth Repair for Windows

My Bluetooth toggle kept disappearing for days, and I got tired of messing with drivers just to reconnect my headphones. I made this so I could click one thing and get back to what I was doing. It was also a good excuse to get more practice with Java.

## Run it

1. [Download the ZIP for Windows 11 (64-bit)](https://github.com/michaelmarsillo/bluetooth-repair/releases/latest/download/bluetooth-repair-windows-x64.zip).
2. Extract the whole ZIP, then double-click **Repair Bluetooth.exe** and approve the admin prompt. Java is included.

Your Bluetooth devices may disconnect for a few seconds. They stay paired. If they reconnect and Windows still asks for a restart, save your work and restart when you're ready.

The tool fixes one USB Bluetooth radio at a time. If Windows still can't see it after a scan, try a full shutdown.

## Build it yourself

Use `build.ps1` with a Windows JDK 17+ that includes `jpackage`. It runs the simulated tests and builds a portable package. Run the `.exe` with `--check` for a read-only check of your adapter.
