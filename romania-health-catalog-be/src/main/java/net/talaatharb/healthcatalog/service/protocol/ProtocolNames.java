package net.talaatharb.healthcatalog.service.protocol;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.regex.Pattern;

final class ProtocolNames {
	static final Pattern ATC = Pattern.compile("[A-Z]\\d{2}[A-Z]{2}\\d{2}");
	static final Pattern HEADER = Pattern.compile(
			"\\bcod\\s*\\(\\s*([A-Z0-9][A-Z0-9 -]{2,30})\\s*\\)\\s*:",
			Pattern.CASE_INSENSITIVE);

	private ProtocolNames() { }

	static String normalize(String text) {
		return Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKD)
				.replaceAll("\\p{M}+", "").toUpperCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
	}

	static String key(String text) {
		if (text.contains("+")) {
			return Arrays.stream(text.split("\\+")).map(ProtocolNames::key)
					.sorted().collect(Collectors.joining("+"));
		}
		return normalize(text)
				.replaceAll("\\b(?:COMBINATII|COMBINATIE|DCI)\\b", "")
				.replaceAll("\\b(?:SODIUM|NATRICUM)\\b", "")
				.replace("METOXI-POLIETILENGLICOL", "METHOXY POLYETHYLENE GLYCOL")
				.replace("METOXYPOLYETHYLENE", "METHOXY POLYETHYLENE")
				.replaceAll("UM(?=VALERAT|ACETAT|NATRICUM)", "UM ")
				.replaceAll("(?:UM)+\\b", "")
				.replaceAll("[^A-Z0-9]", "");
	}
}
