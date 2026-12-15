package one.tv;

public final class TdtClassificationTest {
    @org.junit.Test public void runChecks() throws Exception { main(new String[0]); }
    public static void main(String[] args) {
        expect("Servicio 1", "SERVICE_TYPE_AUDIO", Channels.Service.RADIO);
        expect("Rádio 3", "SERVICE_TYPE_AUDIO_VIDEO", Channels.Service.RADIO);
        expect("Cadena SER Madrid", null, Channels.Service.RADIO);
        expect("LOS40", "SERVICE_TYPE_OTHER", Channels.Service.RADIO);
        expect("Radio Marca TV", "SERVICE_TYPE_AUDIO_VIDEO", Channels.Service.TV);
        expect("La 1 HD", null, Channels.Service.TV);
        expectFrequency("ATV 474.25 MHz", "", true);
        expectFrequency("474000000", "", true);
        expectFrequency("Frecuencia: 474000", "", true);
        expectFrequency("474.000", "", true);
        expectFrequency("474 MHz", "21", true);
        expectFrequency(null, "522000", true);
        expectFrequency("24h", "24", false);
        expectFrequency("7.1", "7", false);
        expectFrequency("La 1 HD", "474000000", false);
        System.out.println("TDT classification: OK");
    }

    private static void expectFrequency(String name, String number, boolean expected) {
        if (Channels.isFrequencyOnly(name, number) != expected) {
            throw new AssertionError("Unexpected frequency classification: " + name + " / " + number);
        }
    }

    private static void expect(String name, String label, Channels.Service expected) {
        Channels.Service actual = Channels.Service.forChannel(name, label);
        if (actual != expected) throw new AssertionError(name + " should be " + expected + ", got " + actual);
    }
}
