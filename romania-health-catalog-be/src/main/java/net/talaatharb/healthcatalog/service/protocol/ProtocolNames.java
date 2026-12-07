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
	private static final Pattern MARKS = Pattern.compile("\\p{M}+");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");
	private static final Pattern COMBINATION_WORDS = Pattern.compile("\\b(?:COMBINATII|COMBINATIE|DCI)\\b");
	private static final Pattern SALTS = Pattern.compile("\\b(?:SODIUM|NATRICUM)\\b");
	private static final Pattern JOINED_SUFFIX = Pattern.compile("UM(?=VALERAT|ACETAT|NATRICUM)");
	private static final Pattern LATIN_SUFFIX = Pattern.compile("(?:UM)+\\b");
	private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^A-Z0-9]");

	private ProtocolNames() { }

	static String normalize(String text) {
		String value = MARKS.matcher(Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKD))
				.replaceAll("").toUpperCase(Locale.ROOT);
		return WHITESPACE.matcher(value).replaceAll(" ").trim();
	}

	static String key(String text) {
		if (text.contains("+")) {
			return Arrays.stream(text.split("\\+")).map(ProtocolNames::key)
					.sorted().collect(Collectors.joining("+"));
		}
		String value = COMBINATION_WORDS.matcher(normalize(text)).replaceAll("");
		value = SALTS.matcher(value).replaceAll("")
				.replace("METOXI-POLIETILENGLICOL", "METHOXY POLYETHYLENE GLYCOL")
				.replace("METOXYPOLYETHYLENE", "METHOXY POLYETHYLENE");
		value = JOINED_SUFFIX.matcher(value).replaceAll("UM ");
		value = LATIN_SUFFIX.matcher(value).replaceAll("");
		return NON_ALPHANUMERIC.matcher(value).replaceAll("");
	}
}
