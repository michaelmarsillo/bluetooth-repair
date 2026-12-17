import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class BluetoothRepairTest {
    private static final String RADIO = "USB\\VID_FFFF&PID_FFFE&MI_00\\TEST_RADIO";
    private static final String STARTED = "DEVPKEY_Device_DevNodeStatus [UINT32]:\r\n"
        + "    0x00000008 (8)\r\nDEVPKEY_Device_ProblemCode [UINT32]:\r\n    0x00000000 (0)\r\n";

    public static void main(String[] args) throws Exception {
        String headphones = "Instance ID: BTHENUM\\DEV_TEST\\HEADPHONES\r\n";
        require(BluetoothRepair.selectRadio(headphones) == null, "ignore paired headphones");
        require(RADIO.equals(BluetoothRepair.selectRadio(headphones + "ID: " + RADIO)), "select a USB radio");
        require(BluetoothRepair.selectRadio("ID: " + RADIO + "\" /reboot") == null, "reject malformed IDs");
        expectAmbiguous("ID: " + RADIO + "\r\nID: USB\\VID_FFFF&PID_FFFD\\SECOND_RADIO");

        var started = BluetoothRepair.readProperties(RADIO, STARTED);
        require(started.started(), "parse Windows' started and problem status");
        var disabled = new BluetoothRepair.Radio(RADIO, 0, 22);
        var restartNeeded = new BluetoothRepair.Radio(RADIO, 0, 14);
        String restart = "/restart-device " + RADIO;
        String enable = "/enable-device " + RADIO;

        expectRepair("restart", new BluetoothRepair.Radio[] {started}, List.of(0), List.of(restart), 0, true, true);
        expectRepair("enable", new BluetoothRepair.Radio[] {disabled, started}, List.of(0), List.of(enable), 0, true, true);
        expectRepair("rescan and recover", new BluetoothRepair.Radio[] {null, null, started}, List.of(0, 0),
            List.of("/scan-devices", restart), 0, true, true);
        expectRepair("still missing after scan", new BluetoothRepair.Radio[] {null}, List.of(0),
            List.of("/scan-devices"), 1, false, true);
        expectRepair("device already needs a PC restart", new BluetoothRepair.Radio[] {restartNeeded}, List.of(),
            List.of(), 3010, false, true);
        expectRepair("Windows requests a restart", new BluetoothRepair.Radio[] {started}, List.of(3010),
            List.of(restart), 3010, false, true);
        expectRepair("service did not start", new BluetoothRepair.Radio[] {started}, List.of(0),
            List.of(restart), 1, true, false);
        System.out.println("Passed 12 simulated checks. No real device or service was changed.");
    }

    private static void expectAmbiguous(String devices) {
        try {
            BluetoothRepair.selectRadio(devices);
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("Ambiguous radio list must fail closed.");
    }

    private static void expectRepair(String name, BluetoothRepair.Radio[] readings, List<Integer> exitCodes,
            List<String> expectedCommands, int expectedResult, boolean expectService, boolean serviceWorks) throws Exception {
        var exitQueue = new ArrayDeque<>(exitCodes);
        var commands = new ArrayList<String>();
        class FakeWindows implements BluetoothRepair.WindowsBluetooth {
            int reading;
            int serviceStarts;
            public BluetoothRepair.Radio readRadio() {
                return readings[Math.min(reading++, readings.length - 1)];
            }
            public int pnp(String... args) {
                commands.add(String.join(" ", Arrays.asList(args)));
                return exitQueue.remove();
            }
            public boolean startSupportService() {
                serviceStarts++;
                return serviceWorks;
            }
            public void waitForHardware() {}
        }
        var fake = new FakeWindows();
        require(BluetoothRepair.repair(fake) == expectedResult && commands.equals(expectedCommands)
            && fake.serviceStarts == (expectService ? 1 : 0), name);
    }

    private static void require(boolean accepted, String name) {
        if (!accepted) throw new AssertionError("Failed: " + name);
    }
}
