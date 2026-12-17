package io.github.lengsukq.opaldesk.net;

import static io.github.lengsukq.opaldesk.net.NetworkAddressPolicy.Purpose.*;
import static io.github.lengsukq.opaldesk.net.NetworkAddressPolicy.selectIpv4;
import static org.junit.Assert.*;

import io.github.lengsukq.opaldesk.net.NetworkAddressPolicy.InterfaceSnapshot;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

/** Shared test cases compiled into both daemon and helper JVM suites. */
public class NetworkAddressPolicyTest {
    private final InterfaceSnapshot wifi = new InterfaceSnapshot("wlan0", "192.168.1.5", true);
    private final InterfaceSnapshot ethernet = new InterfaceSnapshot("eth0", "10.1.0.2", true);
    private final InterfaceSnapshot usb = new InterfaceSnapshot("RNDIS0", "192.168.42.1", true);
    private final InterfaceSnapshot cellular = new InterfaceSnapshot("rmnet0", "10.2.0.3", true);

    @Test public void wifiAndUsbAreSelectedIndependentlyAcrossNetworkChanges() {
        var all = Arrays.asList(cellular, usb, ethernet, wifi);
        assertEquals(wifi.ipv4, selectIpv4(all, WEB_ACTIVATION));
        assertEquals(wifi.ipv4, selectIpv4(all, CAST));
        assertEquals(wifi.ipv4, selectIpv4(all, LOCAL_ADB));
        assertEquals(usb.ipv4, selectIpv4(all, USB_TETHER));

        var unplugged = Arrays.asList(cellular, ethernet);
        assertEquals(ethernet.ipv4, selectIpv4(unplugged, WEB_ACTIVATION));
        assertEquals("", selectIpv4(unplugged, USB_TETHER));
        assertEquals("", selectIpv4(Collections.emptyList(), CAST));
    }

    @Test public void adbFallbackIsNeverAdvertisedAsALanAddress() {
        var vpn = Arrays.asList(new InterfaceSnapshot("utun0", "10.8.0.1", true),
                new InterfaceSnapshot("tap0", "10.8.0.2", true));
        assertEquals("127.0.0.1", selectIpv4(vpn, LOCAL_ADB));
        assertEquals("", selectIpv4(vpn, WEB_ACTIVATION));
        assertEquals("", selectIpv4(vpn, CAST));
        var mobile = Collections.singletonList(cellular);
        assertEquals(cellular.ipv4, selectIpv4(mobile, LOCAL_ADB));
        assertEquals("", selectIpv4(mobile, WEB_ACTIVATION));
        assertEquals("", selectIpv4(mobile, CAST));
    }

    @Test public void usbFallbackDoesNotWidenWebOrDiscoveryScope() {
        var fallback = new InterfaceSnapshot("ncm0", "100.64.1.5", false);
        var onlyUsb = Collections.singletonList(fallback);
        assertEquals(fallback.ipv4, selectIpv4(onlyUsb, USB_TETHER));
        assertEquals(usb.ipv4, selectIpv4(Arrays.asList(fallback, usb), USB_TETHER));
        assertEquals("", selectIpv4(onlyUsb, WEB_ACTIVATION));
        assertEquals(usb.ipv4, selectIpv4(Collections.singletonList(usb), WEB_ACTIVATION));
        for (String name : Arrays.asList("ap0", "ncm0", "usb0", "rndis0", "tun0", "rmnet0", "en0")) {
            assertFalse(name, NetworkAddressPolicy.isDiscoveryInterface(name));
        }
        assertTrue(NetworkAddressPolicy.isDiscoveryInterface("swlan0"));
        assertTrue(NetworkAddressPolicy.isDiscoveryInterface("eth0"));
    }
}
