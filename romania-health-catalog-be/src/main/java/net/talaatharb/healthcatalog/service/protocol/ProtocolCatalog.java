package net.talaatharb.healthcatalog.service.protocol;

import static net.talaatharb.healthcatalog.service.protocol.ProtocolNames.normalize;

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

final class ProtocolCatalog {
	private static final long MAX_XML_BYTES = 2L * 1024 * 1024 * 1024;
	private static final int MAX_KEY_CACHE = 32_768;
	private static final int MAX_TYPO_CACHE = 4_096;
	private static final Pattern TOKENS = Pattern.compile("[A-Z0-9]+");
	private static final Pattern SALT_WORDS = Pattern.compile("\\b(?:SODIUM|NATRICUM)\\b");
	private static final Pattern SIMPLE_NAME = Pattern.compile("[A-Z]{10,}");
	private final Map<String, Set<Entry>> byKey = new LinkedHashMap<>();
	private final Map<String, Set<Entry>> byAtc = new LinkedHashMap<>();
	private final Map<String, String> bareAliases = new LinkedHashMap<>();
	private final Map<String, String> keyCache = new LinkedHashMap<>();
	private final Map<String, Set<Entry>> typoCache = new LinkedHashMap<>();

	record Entry(String name, String atc, String list, String disease, String program,
			boolean packageEntry, boolean historicalFallback) { }
	record Match(int start, int end, String text, Set<Entry> entries, boolean typo) { }

	static ProtocolCatalog read(Path file, LocalDate date) throws IOException {
		try (var input = new BufferedInputStream(Files.newInputStream(file))) {
			input.mark(2);
			byte[] signature = input.readNBytes(2);
			input.reset();
			if (signature.length == 2 && signature[0] == 'P' && signature[1] == 'K') {
				try (var zip = new ZipFile(file.toFile())) {
					var entries = zip.stream().filter(e -> !e.isDirectory()
							&& e.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".xml")).toList();
					if (entries.size() != 1) {
						throw new IllegalArgumentException("Protocol catalog ZIP must contain exactly one XML file");
					}
					try (var xml = zip.getInputStream(entries.getFirst())) {
						return parse(xml, date);
					}
				}
			}
			return parse(input, date);
		}
	}

	private static ProtocolCatalog parse(InputStream input, LocalDate date) throws IOException {
		var factory = XMLInputFactory.newFactory();
		factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
		factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
		factory.setXMLResolver((publicId, systemId, base, namespace) -> {
			throw new XMLStreamException("External XML entities are not permitted");
		});
		var catalog = new ProtocolCatalog();
		XMLStreamReader reader = null;
		try {
			reader = factory.createXMLStreamReader(new LimitedInput(input));
			boolean rootSeen = false;
			while (reader.hasNext()) {
				int event = reader.next();
				if (event == XMLStreamConstants.DTD) {
					throw new IllegalArgumentException("Catalog XML must not contain a DTD");
				}
				if (event != XMLStreamConstants.START_ELEMENT) continue;
				if (!rootSeen) {
					if (!"Catalogues".equals(reader.getLocalName())) {
						throw new IllegalArgumentException("Expected a Catalogues XML document");
					}
					rootSeen = true;
				}
				String tag = reader.getLocalName();
				if (!Set.of("Drug", "CopaymentListActiveSubst", "CopaymentListDrug").contains(tag)) continue;
				boolean drug = "Drug".equals(tag);
				boolean pack = "CopaymentListDrug".equals(tag);
				catalog.accept(drug, pack, attr(reader, pack ? "hgDci" : "activeSubstance"),
						attr(reader, pack ? "hgAtc" : drug ? "atc" : "aTC"),
						attr(reader, "copaymentListType"), attr(reader, pack ? "diseaseCode" : "diseasecategory"),
						attr(reader, "nhpCode"), attr(reader, "validFrom"), attr(reader, "validTo"), date);
			}
		} catch (XMLStreamException ex) {
			throw new IOException("Unable to parse the protocol substance catalog", ex);
		} finally {
			if (reader != null) {
				try {
					reader.close();
				} catch (XMLStreamException ex) {
					throw new IOException("Unable to close the protocol substance catalog", ex);
				}
			}
		}
		catalog.validate();
		return catalog;
	}

	void accept(boolean drug, boolean pack, String name, String atc, String list, String disease,
			String program, String start, String end, LocalDate date) {
		name = normalize(name);
		atc = normalize(atc);
		if (name.isEmpty() || !ProtocolNames.ATC.matcher(atc).matches() || name.equals("COMBINATII")) return;
		if (!drug && !validOn(normalize(start), normalize(end), date)) return;
		add(new Entry(name, atc, normalize(list), normalize(disease), normalize(program), pack, drug));
	}

	void validate() {
		if (byKey.isEmpty()) throw new IllegalArgumentException("Catalog contains no usable DCI/ATC mappings");
	}

	private void add(Entry entry) {
		typoCache.clear();
		bareAliases.computeIfAbsent(entry.name(), name -> SALT_WORDS.matcher(name).replaceAll("").trim());
		String key = ProtocolNames.key(entry.name());
		byKey.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(entry);
		if (entry.name().endsWith("UM")) {
			byKey.computeIfAbsent(key + "A", ignored -> new LinkedHashSet<>()).add(entry);
			byKey.computeIfAbsent(key + "E", ignored -> new LinkedHashSet<>()).add(entry);
		}
		if (entry.name().endsWith(" PEGOL")) {
			byKey.computeIfAbsent(ProtocolNames.key(entry.name().replaceFirst(" PEGOL$", "")),
					ignored -> new LinkedHashSet<>()).add(entry);
		}
		byAtc.computeIfAbsent(entry.atc(), ignored -> new LinkedHashSet<>()).add(entry);
	}

	List<Match> matches(String text) {
		String normalized = normalize(text);
		var tokens = new ArrayList<int[]>();
		var matcher = TOKENS.matcher(normalized);
		while (matcher.find()) tokens.add(new int[] {matcher.start(), matcher.end()});
		var found = new ArrayList<Match>();
		for (int start = 0; start < tokens.size(); start++) {
			for (int end = start; end < Math.min(tokens.size(), start + 10); end++) {
				int from = tokens.get(start)[0], to = tokens.get(end)[1];
				String phrase = normalized.substring(from, to);
				var entries = byKey.get(cachedKey(phrase));
				if (entries != null) found.add(new Match(from, to, phrase, entries, false));
			}
		}
		// A fixed-dose combination wins over its contained ingredients.
		found.sort(Comparator.comparingInt((Match m) -> m.end() - m.start()).reversed());
		var result = new ArrayList<Match>();
		for (var match : found) {
			if (result.stream().noneMatch(other -> match.start() < other.end() && match.end() > other.start())) {
				result.add(match);
			}
		}
		for (var token : tokens) {
			if (result.stream().anyMatch(m -> token[0] < m.end() && token[1] > m.start())) continue;
			String phrase = normalized.substring(token[0], token[1]);
			if (!phrase.endsWith("UM") || phrase.length() < 10) continue;
			var approximate = typoCache.get(phrase);
			if (approximate == null) {
				approximate = approximate(phrase);
				if (phrase.length() <= 256 && approximate.size() <= 64) {
					if (typoCache.size() >= MAX_TYPO_CACHE) typoCache.remove(typoCache.keySet().iterator().next());
					typoCache.put(phrase, approximate);
				}
			}
			if (approximate.stream().map(e -> ProtocolNames.key(e.name())).distinct().count() == 1) {
				result.add(new Match(token[0], token[1], phrase, approximate, true));
			}
		}
		return result;
	}

	private String cachedKey(String phrase) {
		if (phrase.length() > 256) return ProtocolNames.key(phrase);
		String key = keyCache.get(phrase);
		if (key == null) {
			key = ProtocolNames.key(phrase);
			if (keyCache.size() >= MAX_KEY_CACHE) keyCache.remove(keyCache.keySet().iterator().next());
			keyCache.put(phrase, key);
		}
		return key;
	}

	private Set<Entry> approximate(String phrase) {
		String key = cachedKey(phrase);
		var approximate = new LinkedHashSet<Entry>();
		byKey.forEach((target, entries) -> {
			if ((Math.abs(target.length() - key.length()) <= 1 && oneEditApart(key, target))
					|| entries.stream().anyMatch(e -> nearAlias(phrase, e.name()))) {
				approximate.addAll(entries);
			}
		});
		return approximate;
	}

	private static boolean oneEditApart(String first, String second) {
		int a = 0, b = 0, edits = 0;
		while (a < first.length() && b < second.length()) {
			if (first.charAt(a) == second.charAt(b)) { a++; b++; continue; }
			if (++edits > 1) return false;
			if (first.length() >= second.length()) a++;
			if (second.length() >= first.length()) b++;
		}

		return edits + first.length() - a + second.length() - b == 1;
	}

	private static boolean twoMissingLetters(String first, String second) {
		if (!SIMPLE_NAME.matcher(second).matches() || Math.abs(first.length() - second.length()) != 2
				|| 1 - 2.0 / (first.length() + second.length()) < .92) return false;
		String shorter = first.length() < second.length() ? first : second;
		String longer = first.length() < second.length() ? second : first;
		int a = 0, b = 0;
		while (a < shorter.length() && b < longer.length()) {
			if (shorter.charAt(a) == longer.charAt(b)) a++;
			b++;
		}
		return a == shorter.length();
	}

	private boolean nearAlias(String phrase, String name) {
		String bare = bareAliases.get(name);
		return SIMPLE_NAME.matcher(bare).matches() && (oneEditApart(phrase, bare) || twoMissingLetters(phrase, bare));
	}

	Set<Entry> entriesForAtc(String atc) {
		return byAtc.getOrDefault(atc, Set.of());
	}

	List<Entry> preferred(Set<Entry> entries, String context) {
		var current = entries.stream().filter(e -> !e.historicalFallback()).toList();
		var usable = current.isEmpty() ? List.copyOf(entries) : current;
		var contextual = usable.stream().filter(e -> inContext(e, context)).toList();
		return contextual.isEmpty() ? usable : contextual;
	}

	boolean reimbursed(String name, String atc, String context) {
		return entriesForAtc(atc).stream().anyMatch(e -> e.name().equals(name)
				&& e.packageEntry() && inContext(e, context));
	}

	private static boolean inContext(Entry entry, String context) {
		var lists = Pattern.compile("(?<![A-Z0-9])(?:C[123]|E[12]|[ABD])(?![A-Z0-9])").matcher(context);
		var allowedLists = new LinkedHashSet<String>();
		while (lists.find()) allowedLists.add(lists.group());
		if (!allowedLists.isEmpty() && !allowedLists.contains(entry.list())) return false;
		var programs = Pattern.compile("\\bP\\s*(\\d+(?:\\.\\d+)*)").matcher(context);
		boolean programSpecified = false, programMatches = false;
		while (programs.find()) {
			programSpecified = true;
			String p = programs.group(1);
			programMatches |= entry.program().equals(p) || entry.program().startsWith(p + ".");
		}
		if (programSpecified && entry.list().equals("C2") && !programMatches) return false;
		var diseases = Pattern.compile("\\bG\\s*0*(\\d+)\\s*\\.?\\s*([A-Z])?").matcher(context);
		boolean diseaseSpecified = false, diseaseMatches = false;
		while (diseases.find()) {
			diseaseSpecified = true;
			String suffix = diseases.group(2) == null ? "" : diseases.group(2);
			diseaseMatches |= entry.disease().equals("G" + diseases.group(1) + suffix);
		}
		return !diseaseSpecified || !entry.list().equals("C1") || diseaseMatches;
	}

	private static boolean validOn(String start, String end, LocalDate date) {
		try {
			return (start.isEmpty() || !LocalDate.parse(start.substring(0, Math.min(10, start.length()))).isAfter(date))
					&& (end.isEmpty() || !LocalDate.parse(end.substring(0, Math.min(10, end.length()))).isBefore(date));
		} catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("Invalid catalog validity date", ex);
		}
	}

	private static String attr(XMLStreamReader reader, String name) {
		return normalize(reader.getAttributeValue(null, name));
	}

	private static final class LimitedInput extends FilterInputStream {
		private long count;
		LimitedInput(InputStream input) { super(input); }
		@Override public int read() throws IOException {
			int value = in.read();
			if (value != -1) check(1);
			return value;
		}
		@Override public int read(byte[] bytes, int offset, int length) throws IOException {
			int read = in.read(bytes, offset, length);
			if (read > 0) check(read);
			return read;
		}
		private void check(int bytes) {
			count += bytes;
			if (count > MAX_XML_BYTES) throw new IllegalArgumentException("Catalog XML exceeds 2 GiB");
		}
	}
}
