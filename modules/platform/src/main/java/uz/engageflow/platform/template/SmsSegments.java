package uz.engageflow.platform.template;

/**
 * SMS segment counting for cost estimates (TZ section 9: "SMS narxlari va segment hisoblash").
 * GSM-7 text: 160 chars in one segment, 153 per segment when concatenated; extension characters
 * count twice. Anything outside GSM-7 is sent as UCS-2: 70 code units, 67 when concatenated.
 *
 * <p>Note: Uzbek Latin o‘ / g‘ written with U+2018 or U+02BB are not GSM-7 and switch the whole
 * message to UCS-2; an apostrophe (U+0027) keeps it GSM-7.
 */
public final class SmsSegments {

    private static final String GSM_BASIC =
            "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?"
                    + "¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
    private static final String GSM_EXTENSION = "^{}\\[~]|€\f";

    private SmsSegments() {
    }

    public record Count(String encoding, int units, int segments) {
    }

    public static Count count(String text) {
        int gsmUnits = 0;
        boolean gsm = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (GSM_BASIC.indexOf(c) >= 0) {
                gsmUnits++;
            } else if (GSM_EXTENSION.indexOf(c) >= 0) {
                gsmUnits += 2;
            } else {
                gsm = false;
                break;
            }
        }
        if (gsm) {
            return new Count("gsm7", gsmUnits, segments(gsmUnits, 160, 153));
        }
        int ucsUnits = text.length(); // UTF-16 code units, surrogate pairs count as two
        return new Count("ucs2", ucsUnits, segments(ucsUnits, 70, 67));
    }

    private static int segments(int units, int single, int multi) {
        if (units == 0) {
            return 0;
        }
        return units <= single ? 1 : (units + multi - 1) / multi;
    }
}
