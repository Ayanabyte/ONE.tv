package one.tv;

public final class TdtClassificationTest {
    public static void main(String[] args) {
        expect("Servicio 1", "SERVICE_TYPE_AUDIO", Channels.Service.RADIO);
        expect("Rádio 3", "SERVICE_TYPE_AUDIO_VIDEO", Channels.Service.RADIO);
        expect("Cadena SER Madrid", null, Channels.Service.RADIO);
        expect("LOS40", "SERVICE_TYPE_OTHER", Channels.Service.RADIO);
        expect("Radio Marca TV", "SERVICE_TYPE_AUDIO_VIDEO", Channels.Service.TV);
        expect("La 1 HD", null, Channels.Service.TV);
        System.out.println("TDT classification: OK");
    }

    private static void expect(String name, String label, Channels.Service expected) {
        Channels.Service actual = Channels.Service.forChannel(name, label);
        if (actual != expected) throw new AssertionError(name + " should be " + expected + ", got " + actual);
    }
}
