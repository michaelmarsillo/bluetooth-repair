import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class BluetoothRepair {
    private static final String BLUETOOTH_CLASS = "{e0cbf06c-cd8b-4647-bb8a-263b43f0f974}";
    private static final int DEVICE_DISABLED = 22;
    private static final int DEVICE_NEEDS_RESTART = 14;
    private static final int REBOOT_REQUIRED = 3010;
    private static final int DRIVER_STARTED = 0x8;
    private static final Pattern RADIO_ID = Pattern.compile(
        "(?im)^\\h*[^:\\r\\n]{1,100}:\\h*(USB\\\\VID_[\\da-f]{4}&PID_[\\da-f]{4}"
            + "(?:&[a-z0-9_]+)*\\\\[a-z0-9_&.-]+)\\h*$");
    private static final Pattern REBOOT_FLAG = Pattern.compile(
        "(?im)^\\h*DEVPKEY_Device_IsRebootRequired\\h+\\[Boolean\\]\\h*:\\s*TRUE\\b");

    record Radio(String instanceId, int status, int problem, boolean rebootPending) {
        boolean started() {
            return (status & DRIVER_STARTED) != 0 && problem == 0;
        }

        boolean needsRestart() {
            return rebootPending || problem == DEVICE_NEEDS_RESTART;
        }
    }

    private record CommandResult(int exitCode, String output) {}

    interface WindowsBluetooth {
        Radio readRadio() throws Exception;
        int pnp(String... args) throws Exception;
        boolean startSupportService() throws Exception;
        void waitForHardware() throws InterruptedException;
    }

    public static void main(String[] args) {
        boolean checkOnly = Arrays.equals(args, new String[] {"--check"});
        boolean elevatedRelaunch = Arrays.equals(args, new String[] {"--repair"});
        if (args.length != 0 && !checkOnly && !elevatedRelaunch) {
            System.err.println("Double-click to repair, or use --check to view status without changing Bluetooth.");
            System.exit(2);
        }

        int result;
        boolean pause = false;
        try {
            var windows = new LocalWindows();
            if (checkOnly) {
                Radio radio = windows.readRadio();
                System.out.println(radio == null ? "No USB Bluetooth radio was found."
                    : radio.started() ? "One USB Bluetooth radio is present and started."
                    : "A USB Bluetooth radio is present. Device Manager problem code: " + radio.problem());
                if (radio != null && radio.needsRestart()) {
                    System.out.println("Windows is still requesting a PC restart to finish Bluetooth setup.");
                }
                result = radio != null && radio.started() ? 0 : 2;
            } else if (windows.isAdministrator()) {
                pause = true;
                result = repairWithLock(windows);
            } else if (elevatedRelaunch) {
                throw new IOException("Windows did not grant administrator access.");
            } else {
                windows.launchAsAdministrator();
                result = 0;
            }
        } catch (Exception failure) {
            pause = !checkOnly;
            System.err.println("Bluetooth repair stopped. " + failure.getMessage());
            result = 1;
        }

        if (pause && System.console() != null) {
            System.console().readLine("%nPress Enter to close.");
        }
        System.exit(result);
    }

    private static int repairWithLock(WindowsBluetooth windows) throws Exception {
        Path lockPath = Path.of(System.getProperty("java.io.tmpdir"), "windows-usb-bluetooth-repair.lock");
        try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock lock = channel.tryLock()) {
            if (lock == null) {
                System.err.println("A Bluetooth repair is already running.");
                return 1;
            }
            return repair(windows);
        }
    }

    static int repair(WindowsBluetooth windows) throws Exception {
        Radio radio = windows.readRadio();
        if (radio == null) {
            System.out.println("Windows cannot see the USB Bluetooth radio. Scanning for hardware changes.");
            int scanExit = windows.pnp("/scan-devices");
            if (scanExit == REBOOT_REQUIRED) return requestRestart(waitForRadio(windows, true));
            if (scanExit != 0) System.err.println("The hardware scan returned exit code " + scanExit + ".");

            radio = waitForRadio(windows, false);
            if (radio == null) {
                System.out.println("Windows still cannot see the radio. Hold Shift while choosing Shut down,"
                    + " wait one minute, then turn the PC on again.");
                return 1;
            }
        }

        if (radio.needsRestart()) return requestRestart(radio);
        System.out.println("Repairing the USB Bluetooth radio. Connected accessories may disconnect briefly.");
        String action = radio.problem() == DEVICE_DISABLED ? "/enable-device" : "/restart-device";
        int result = windows.pnp(action, radio.instanceId());
        if (result != 0 && result != REBOOT_REQUIRED) {
            System.err.println("The device command returned exit code " + result + ".");
        }

        radio = waitForRadio(windows, true);
        if (result == REBOOT_REQUIRED || (radio != null && radio.needsRestart())) return requestRestart(radio);
        if (radio == null || !radio.started()) {
            System.err.println(radio == null ? "The radio did not reappear."
                : "The radio did not start. Device Manager problem code: " + radio.problem() + ".");
            return 1;
        }

        boolean serviceRunning = windows.startSupportService();
        System.out.println("Windows reports the radio is started. Check Settings > Bluetooth & devices.");
        return result == 0 && serviceRunning ? 0 : 1;
    }

    private static Radio waitForRadio(WindowsBluetooth windows, boolean requireStarted) throws Exception {
        Radio radio = null;
        for (int attempt = 0; attempt < 12; attempt++) {
            radio = windows.readRadio();
            if (radio != null && (!requireStarted || radio.started() || radio.problem() == DEVICE_NEEDS_RESTART)) {
                return radio;
            }
            windows.waitForHardware();
        }
        return radio;
    }

    private static int requestRestart(Radio radio) {
        System.out.println(radio != null && radio.started()
            ? "Windows reports the Bluetooth radio is running. If your devices reconnect, you can keep using Bluetooth."
            : "Windows hasn't confirmed that the Bluetooth radio is running yet.");
        System.out.println("Windows requested a PC restart to finish Bluetooth setup. Save your work and restart when ready.");
        return REBOOT_REQUIRED;
    }

    static String selectRadio(String pnpOutput) {
        List<String> radios = RADIO_ID.matcher(pnpOutput).results()
            .map(match -> match.group(1).toUpperCase(Locale.ROOT)).distinct().toList();
        if (radios.size() > 1) {
            throw new IllegalStateException("More than one USB Bluetooth radio was found. Unplug any extra dongles and try again.");
        }
        return radios.isEmpty() ? null : radios.get(0);
    }

    static Radio readProperties(String instanceId, String properties) {
        return new Radio(instanceId, readProperty(properties, "DEVPKEY_Device_DevNodeStatus"),
            readProperty(properties, "DEVPKEY_Device_ProblemCode"), REBOOT_FLAG.matcher(properties).find());
    }

    private static int readProperty(String output, String name) {
        var value = Pattern.compile("(?im)^\\h*" + Pattern.quote(name)
            + "\\h+\\[UINT32\\]\\h*:\\s*0x([0-9a-f]{1,8})\\b").matcher(output);
        if (!value.find()) throw new IllegalStateException("PnPUtil did not report " + name + ".");
        return Integer.parseUnsignedInt(value.group(1), 16);
    }

    private static final class LocalWindows implements WindowsBluetooth {
        private final Path system32 = Path.of(System.getenv("SystemRoot"), "System32");
        private final Path pnpUtil = system32.resolve("pnputil.exe");
        private final Path powershell = system32.resolve("WindowsPowerShell/v1.0/powershell.exe");

        @Override
        public Radio readRadio() throws Exception {
            CommandResult devices = capture(pnpUtil, "/enum-devices", "/connected", "/class", BLUETOOTH_CLASS);
            if (devices.exitCode() != 0) throw new IOException("Windows could not list connected Bluetooth devices.");
            String instance = selectRadio(devices.output());
            if (instance == null) return null;

            CommandResult details = capture(pnpUtil, "/enum-devices", "/instanceid", instance, "/properties");
            if (details.exitCode() != 0) throw new IOException("Windows could not read the Bluetooth radio status.");
            if (selectRadio(details.output()) == null) return null;
            return readProperties(instance, details.output());
        }

        @Override
        public int pnp(String... args) throws Exception {
            Process process = command(pnpUtil, args).inheritIO().start();
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                throw new IOException("Windows is still processing the device command. Wait before trying again.");
            }
            return process.exitValue();
        }

        @Override
        public boolean startSupportService() throws Exception {
            int result = shell("$ErrorActionPreference='Stop'; $service=Get-Service -Name bthserv;"
                + "$wait=[TimeSpan]::FromSeconds(8);"
                + "if ($service.Status -eq 'StopPending') { $service.WaitForStatus('Stopped',$wait) };"
                + "if ($service.Status -eq 'Stopped') { $service.Start() };"
                + "$service.WaitForStatus('Running',$wait)").exitCode();
            System.out.println(result == 0 ? "Bluetooth Support Service is running."
                : "Windows did not confirm that Bluetooth Support Service is running.");
            return result == 0;
        }

        @Override
        public void waitForHardware() throws InterruptedException {
            Thread.sleep(600);
        }

        boolean isAdministrator() throws Exception {
            int result = shell("$ErrorActionPreference='Stop';"
                + "$p=[Security.Principal.WindowsPrincipal]::new([Security.Principal.WindowsIdentity]::GetCurrent());"
                + "if ($p.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { exit 0 }; exit 2").exitCode();
            if (result != 0 && result != 2) throw new IOException("Windows could not check administrator access.");
            return result == 0;
        }

        void launchAsAdministrator() throws Exception {
            Path executable = Path.of(ProcessHandle.current().info().command()
                .orElseThrow(() -> new IOException("Windows could not identify the repair launcher.")));
            String fileName = executable.getFileName().toString();
            boolean runningFromJava = fileName.equalsIgnoreCase("java.exe") || fileName.equalsIgnoreCase("javaw.exe");
            String arguments = runningFromJava ? "-cp \"" + System.getProperty("java.class.path") + "\" BluetoothRepair --repair" : "--repair";
            CommandResult started = shell("$ErrorActionPreference='Stop'; Start-Process -Verb RunAs -FilePath "
                + psLiteral(executable.toString()) + " -ArgumentList " + psLiteral(arguments));
            if (started.exitCode() != 0) throw new IOException("Windows did not grant administrator approval for the repair.");
        }

        private CommandResult shell(String script) throws Exception {
            return capture(powershell, "-NoProfile", "-NonInteractive", "-Command", script);
        }

        private static String psLiteral(String text) {
            return "'" + text.replace("'", "''") + "'";
        }

        private static ProcessBuilder command(Path executable, String... args) {
            var command = new java.util.ArrayList<String>();
            command.add(executable.toString());
            command.addAll(List.of(args));
            return new ProcessBuilder(command);
        }

        private static CommandResult capture(Path executable, String... args) throws Exception {
            Process process = command(executable, args).redirectErrorStream(true).start();
            var output = CompletableFuture.supplyAsync(() -> {
                try (var stream = process.getInputStream()) {
                    return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            });
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                throw new IOException("A Windows Bluetooth command timed out. Wait before trying the repair again.");
            }
            return new CommandResult(process.exitValue(), output.get(4, TimeUnit.SECONDS));
        }
    }
}
