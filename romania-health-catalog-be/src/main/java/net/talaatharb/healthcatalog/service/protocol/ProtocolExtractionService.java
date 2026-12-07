package net.talaatharb.healthcatalog.service.protocol;

import static net.talaatharb.healthcatalog.service.protocol.ProtocolNames.normalize;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import lombok.extern.slf4j.Slf4j;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.Evidence;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.EvidenceKind;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.Issue;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.Mapping;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.Source;
import net.talaatharb.healthcatalog.service.protocol.ProtocolPdfReader.Page;
import net.talaatharb.healthcatalog.service.protocol.ProtocolPdfReader.Table;

@Service
@Slf4j
public class ProtocolExtractionService {
	private static final Pattern CODE = Pattern.compile("(?=.*\\d)[A-Z][A-Z0-9 -]+");
	private static final Pattern POSITIVE = Pattern.compile("\\b(?:ESTE INDICAT[AE]?|DOZA RECOMANDATA)\\b");
	private static final Pattern NEGATIVE = Pattern.compile(
			"\\bNU\\s+(?:ESTE INDICAT|SE (?:RECOMANDA|FOLOSESTE)|TREBUIE)|\\bCONTRAINDICAT");
	private static final Pattern DCI_TITLE = Pattern.compile("(?i)^[^\\p{L}]*DCI\\s*:?\\s*(.+)$");
	private final ObjectMapper objectMapper;

	public ProtocolExtractionService(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	public ProtocolExtractionDto process(ProtocolExtractionRequest request) throws IOException {
		Objects.requireNonNull(request, "Extraction request is required");
		Objects.requireNonNull(request.catalogDate(), "Catalog effective date is required");
		Objects.requireNonNull(request.catalog(), "Substance catalog is required");
		log.info("Loading protocol resolution catalog for {}", request.catalogDate());
		var catalog = ProtocolCatalog.read(request.catalog(), request.catalogDate());
		return process(request.index(), request.details(), catalog, request.catalogDate());
	}

	ProtocolExtractionDto process(ProtocolExtractionRequest.Pdf index, List<ProtocolExtractionRequest.Pdf> details,
			ProtocolCatalog catalog, java.time.LocalDate catalogDate) throws IOException {
		Objects.requireNonNull(catalogDate, "Catalog effective date is required");
		Objects.requireNonNull(catalog, "Substance catalog is required");
		validate(index);
		if (details == null || details.isEmpty()) {
			throw new IllegalArgumentException("At least one full protocol PDF is required");
		}
		for (var pdf : details) validate(pdf);
		log.info("Reading protocol index PDF");
		var protocols = readIndex(index);
		log.info("Read {} protocol index entries; resolving index mappings", protocols.size());
		var issues = new LinkedHashSet<Issue>();
		for (var row : protocols.values()) {
			row.indexHasDci = !catalog.matches(row.description).isEmpty();
			resolve(row, row.description, new Evidence(EvidenceKind.INDEX_DCI, row.indexSource, row.description),
					catalog, false, issues);
			var explicit = ProtocolNames.ATC.matcher(normalize(row.description + " " + row.list));
			while (explicit.find()) {
				var entries = catalog.entriesForAtc(explicit.group());
				if (!entries.isEmpty()) {
					addResolved(row, entries, new Evidence(EvidenceKind.INDEX_ATC, row.indexSource,
							row.description + " " + row.list), catalog, false, issues);
				}
			}
		}
		int detailNumber = 0;
		for (var pdf : details) {
			int current = ++detailNumber;
			log.info("Scanning detailed protocol PDF {}/{}", current, details.size());
			var scanner = new ChapterScanner(pdf, protocols, catalog, issues);
			ProtocolPdfReader.read(pdf, page -> {
				scanner.accept(page);
				if (page.number() % 100 == 0) {
					log.info("Scanned {} pages of detailed protocol PDF {}/{}", page.number(), current, details.size());
				}
			});
			log.info("Finished detailed protocol PDF {}/{}", current, details.size());
		}
		log.info("Finalizing protocol mappings and review issues");
		for (var row : protocols.values()) {
			if (row.sources.isEmpty()) issues.add(new Issue(row.code, "No explicit chapter heading found in supplied PDFs"));
			if (row.mappings.isEmpty()) {
				issues.add(new Issue(row.code, "No confirmed substance mappings; review source PDFs and candidates"));
				String prefix = row.code.length() >= 7 ? row.code.substring(0, 7) : "";
				if (ProtocolNames.ATC.matcher(prefix).matches()) {
					addResolved(row, catalog.entriesForAtc(prefix),
							new Evidence(EvidenceKind.ATC_LIKE_PROTOCOL_CODE, row.indexSource, row.code),
							catalog, true, issues);
				}
			}
		}
		var result = protocols.values().stream().map(ProtocolRow::toDto).toList();
		if (result.stream().allMatch(r -> r.mappings().isEmpty())) {
			throw new IllegalArgumentException("No protocol mappings could be confirmed from these inputs");
		}
		log.info("Extracted {} protocols, {} confirmed mappings and {} review issues", result.size(),
				result.stream().mapToInt(r -> r.mappings().size()).sum(), issues.size());
		return new ProtocolExtractionDto(catalogDate, result, List.copyOf(issues));
	}

	/**
	 * Writes a new JSON document only after processing is complete; never overwrites an input or old output.
	 */
	public void writeJson(ProtocolExtractionDto result, Path output) throws IOException {
		if (!output.getFileName().toString().endsWith(".json")) {
			throw new IllegalArgumentException("Protocol output must be a .json file");
		}
		Path destination = output.toAbsolutePath();
		Path staged = Files.createTempFile(destination.getParent(), "protocols-", ".json.tmp");
		try {
			objectMapper.writerWithDefaultPrettyPrinter().without(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
					.writeValue(staged.toFile(), result);
			Files.move(staged, destination);
		} finally {
			Files.deleteIfExists(staged);
		}
	}

	private static void validate(ProtocolExtractionRequest.Pdf pdf) {
		Objects.requireNonNull(pdf, "PDF source is required");
		Objects.requireNonNull(pdf.file(), "Staged PDF file is required");
		var url = Objects.requireNonNull(pdf.url(), "Original PDF URL is required");
		if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null
				|| url.getUserInfo() != null || url.getFragment() != null) {
			throw new IllegalArgumentException("PDF source attribution must be an absolute HTTPS URL");
		}
	}

	private static Map<String, ProtocolRow> readIndex(ProtocolExtractionRequest.Pdf pdf) throws IOException {
		var rows = new LinkedHashMap<String, ProtocolRow>();
		ProtocolPdfReader.read(pdf, page -> {
			boolean found = false;
			for (var table : page.tables()) {
				if (table.rows().getFirst().size() != 4
						|| !normalize(table.rows().getFirst().getFirst()).contains("COD PROTOCOL")) continue;
				found = true;
				for (var cells : table.rows().subList(1, table.rows().size())) {
					String code = normalize(cells.getFirst());
					if (!CODE.matcher(code).matches()) {
						if (!code.isEmpty()) throw new IllegalArgumentException("Unrecognized protocol index code: " + code);
						continue;
					}
					var row = new ProtocolRow(code, cells.get(1).replaceAll("\\s+", " ").trim(),
							cells.get(2).replaceAll("\\s+", " ").trim(),
							cells.get(3).replaceAll("\\s+", " ").trim(), new Source(pdf.url(), page.number()));
					if (rows.putIfAbsent(code, row) != null) {
						throw new IllegalArgumentException("Duplicate protocol index code: " + code);
					}
				}
			}
			if (!found) throw new IllegalArgumentException("No four-column protocol index table on page " + page.number());
		});
		if (rows.isEmpty()) throw new IllegalArgumentException("Protocol index contains no records");
		return rows;
	}

	private static void resolve(ProtocolRow row, String text, Evidence evidence, ProtocolCatalog catalog,
			boolean candidate, Set<Issue> issues) {
		var matches = catalog.matches(text);
		boolean fixed = normalize(text).contains("COMBINAT") && text.contains("+");
		boolean missingCombination = fixed && matches.stream()
				.noneMatch(m -> m.entries().stream().anyMatch(e -> e.name().contains("+")));
		if (missingCombination) {
			issues.add(new Issue(row.code, "Fixed combination could not be resolved as a whole: " + text));
		}
		for (var match : matches) {
			Evidence actual = evidence;
			if (match.typo()) {
				issues.add(new Issue(row.code, "Unique near-exact DCI typo matched: " + match.text()));
				actual = new Evidence(evidence.kind(), evidence.source(),
						"Unique near-exact DCI typo: " + match.text() + ". " + evidence.text());
			}
			addResolved(row, match.entries(), actual, catalog, candidate || missingCombination, issues);
		}
	}

	private static void addResolved(ProtocolRow row, Set<ProtocolCatalog.Entry> entries, Evidence evidence,
			ProtocolCatalog catalog, boolean candidate, Set<Issue> issues) {
		var preferred = catalog.preferred(entries, normalize(row.list));
		var atcs = preferred.stream().map(ProtocolCatalog.Entry::atc).distinct().toList();
		boolean atcOnly = evidence.kind() == EvidenceKind.INDEX_ATC
				|| evidence.kind() == EvidenceKind.ATC_LIKE_PROTOCOL_CODE;
		boolean ambiguous = atcs.size() > 1 || (atcOnly && preferred.stream()
				.map(e -> ProtocolNames.key(e.name())).distinct().count() > 1);
		if (ambiguous) {
			issues.add(new Issue(row.code, "Ambiguous substance/ATC association in " + evidence.text()));
		}
		for (var entry : preferred) {
			boolean body = Set.of(EvidenceKind.TREATMENT_HEADING, EvidenceKind.TREATMENT_INDICATION,
					EvidenceKind.TREATMENT_TABLE).contains(evidence.kind());
			String key = entry.name() + "|" + entry.atc();
			boolean fixedComponent = body && normalize(row.description).contains("COMBINAT")
					&& row.description.contains("+") && !entry.name().contains("+");
			boolean adjunct = fixedComponent || (body && !row.group() && !row.mappings.isEmpty() && !row.mappings.containsKey(key));
			boolean review = candidate || ambiguous || entry.historicalFallback() || adjunct;
			Evidence actual = new Evidence(ambiguous ? EvidenceKind.AMBIGUOUS_NAME
					: entry.historicalFallback() ? EvidenceKind.CATALOG_FALLBACK : evidence.kind(),
					evidence.source(), evidence.text());
			var target = review ? row.candidates : row.mappings;
			target.computeIfAbsent(key, ignored -> new MutableMapping(entry.name(), entry.atc(),
					catalog.reimbursed(entry.name(), entry.atc(), normalize(row.list)))).evidence.add(actual);
		}
	}

	private record AttributedLine(String text, Source source) { }
	private record Heading(String code, int end, int titleStart) { }

	private static final class ChapterScanner {
		private final ProtocolExtractionRequest.Pdf source;
		private final Map<String, ProtocolRow> rows;
		private final ProtocolCatalog catalog;
		private final Set<Issue> issues;
		private ProtocolRow current;
		private final List<AttributedLine> pending = new ArrayList<>();
		private List<Float> tableXs = List.of();
		private int tableColumn = -1;
		private int tablePage = -2;

		ChapterScanner(ProtocolExtractionRequest.Pdf source, Map<String, ProtocolRow> rows,
				ProtocolCatalog catalog, Set<Issue> issues) {
			this.source = source; this.rows = rows; this.catalog = catalog; this.issues = issues;
		}

		void accept(Page page) {
			String text = page.text();
			var headings = new ArrayList<Heading>();
			var matcher = ProtocolNames.HEADER.matcher(text);
			while (matcher.find()) {
				int start = matcher.start();
				var introduction = Pattern.compile("(?i)[\\u201c\\u201d\\u201e\"]?Protocol\\s+terapeutic\\s+corespunz")
						.matcher(text.substring(Math.max(0, start - 250), start));
				int titleStart = start;
				while (introduction.find()) titleStart = Math.max(0, start - 250) + introduction.start();
				headings.add(new Heading(normalize(matcher.group(1)), matcher.end(), titleStart));
			}
			for (var line : page.lines().stream().limit(3)
					.filter(l -> l.y() <= 130 && DCI_TITLE.matcher(l.text()).matches()).limit(1).toList()) {
				var dci = DCI_TITLE.matcher(line.text());
				if (!dci.find()) continue;
				String titleKey = ProtocolNames.key(dci.group(1));
				var matches = rows.values().stream().filter(r -> ProtocolNames.key(r.description).equals(titleKey)).toList();
				int offset = text.indexOf(line.text());
				if (matches.size() == 1 && (current == null || !current.code.equals(matches.getFirst().code))
						&& headings.stream().noneMatch(h -> h.titleStart() <= offset
								|| h.code().equals(matches.getFirst().code))) {
					headings.add(new Heading(matches.getFirst().code, offset + line.text().length(), offset));
					issues.add(new Issue(matches.getFirst().code, "Chapter located by unique DCI title, without an explicit protocol code"));
				}
			}
			headings.sort(Comparator.comparingInt(Heading::titleStart));
			int from = 0;
			for (var heading : headings) {
				segment(page, text, from, heading.titleStart());
				current = rows.get(heading.code());
				pending.clear(); tableColumn = -1; tableXs = List.of(); tablePage = -2;
				if (current != null) {
					Source attribution = new Source(source.url(), page.number());
					current.sources.add(attribution);
					String prefix = text.substring(Math.max(0, heading.titleStart() - 300), heading.titleStart());
					var dci = Pattern.compile("(?im)^\\s*DCI\\s*:\\s*([^\\n]+)").matcher(prefix);
					while (dci.find()) resolve(current, dci.group(1),
							new Evidence(EvidenceKind.PROTOCOL_DCI, attribution, dci.group(1)), catalog, false, issues);
				}
				from = heading.end();
			}
			segment(page, text, from, text.length());
		}

		private void segment(Page page, String pageText, int start, int end) {
			if (current == null || end <= start) return;
			Source attribution = new Source(source.url(), page.number());
			String text = pageText.substring(start, end);
			var lines = text.lines().toList();
			if (pending.isEmpty()) {
				var title = new ArrayList<String>();
				for (String line : lines) {
					if (line.isBlank()) continue;
					if (!upperTitle(line)) break;
					title.add(line);
				}
				String heading = String.join(" ", title);
				resolve(current, heading, new Evidence(EvidenceKind.PROTOCOL_DCI, attribution, heading),
						catalog, false, issues);
			}
			var combined = new ArrayList<>(pending);
			lines.forEach(line -> combined.add(new AttributedLine(line, attribution)));
			for (int i = 0; i < combined.size(); i++) {
				String original = combined.get(i).text().trim();
				if (original.startsWith("+") || original.split("\\(", 2)[0].contains(")")) continue;
				String line = original.replaceFirst("^[^\\p{L}0-9]+", "")
						.replaceFirst("^\\d+[.)]\\s*", "");
				String clean = normalize(line);
				String context = normalize(String.join(" ", combined.subList(i, Math.min(combined.size(), i + 3))
						.stream().map(AttributedLine::text).toList()));
				String title = line.split("\\(", 2)[0].replaceFirst("(?i)\\s+cu administrare.*$", "").trim();
				String longer = normalize(String.join(" ", combined.subList(i, Math.min(combined.size(), i + 12))
						.stream().map(AttributedLine::text).toList()));
				for (var match : catalog.matches(clean)) {
					if (match.start() != 0 && !clean.substring(0, match.start()).matches("DCI\\s*:?\\s*")) continue;
					boolean subheading = upperTitle(title) && ProtocolNames.key(title).equals(ProtocolNames.key(match.text()))
							&& longer.matches(".*\\b(?:INDICATI|DOZ[AE]|TRATAMENT|CRITERII DE INCLUDERE).*");
					var positive = POSITIVE.matcher(context);
					boolean indicated = positive.find() && !NEGATIVE.matcher(context).find();
					if (indicated) {
						String subjectKey = ProtocolNames.key(match.text());
						int endOfStatement = Math.min(context.length(), positive.end() + 100);
						indicated = catalog.matches(context.substring(0, endOfStatement)).stream()
								.allMatch(other -> ProtocolNames.key(other.text()).equals(subjectKey));
					}
					if (subheading || indicated) {
						addResolved(current, match.entries(), new Evidence(subheading ? EvidenceKind.TREATMENT_HEADING
								: EvidenceKind.TREATMENT_INDICATION, combined.get(i).source(),
								(subheading ? longer : context).substring(0, Math.min(600, (subheading ? longer : context).length()))),
								catalog, false, issues);
					}
				}
			}
			pending.clear();
			pending.addAll(combined.subList(Math.max(0, combined.size() - 12), combined.size()));
			int firstLine = (int) pageText.substring(0, start).chars().filter(c -> c == '\n').count();
			int lastLine = (int) pageText.substring(0, end).chars().filter(c -> c == '\n').count();
			float top = start == 0 ? 0 : page.lines().get(Math.min(firstLine, page.lines().size() - 1)).y() - 2;
			float bottom = end == pageText.length() ? Float.MAX_VALUE
					: page.lines().get(Math.min(lastLine, page.lines().size() - 1)).y() - 10;
			for (var table : page.tables()) {
				if (table.top() >= top && table.bottom() <= bottom) processTable(table, attribution);
			}
		}

		private void processTable(Table table, Source attribution) {
			int headerRow = -1, column = -1;
			for (int r = 0; r < Math.min(3, table.rows().size()); r++) {
				for (int c = 0; c < table.rows().get(r).size(); c++) {
					String value = normalize(table.rows().get(r).get(c));
					if (value.matches(".*\\b(?:MEDICAMENTE|MEDICAMENT|SUBSTANTA|DCI|PREPARAT|DENUMIRE)\\b.*")
							|| value.matches(".*\\bTIP HGMM\\b.*")) { headerRow = r; column = c; }
				}
				if (column >= 0) break;
			}
			if (column >= 0) {
				String context = normalize(String.join(" ", table.rows().get(headerRow)));
				if (!context.matches(".*\\b(?:INDICATI|DOZE|DOZA|DURATA|TRATAMENT).*")) return;
				tableColumn = column; tableXs = table.xs();
			} else {
				if (attribution.page() != tablePage + 1 || tableColumn < 0 || !sameColumns(table.xs(), tableXs)) return;
				column = tableColumn;
			}
			tablePage = attribution.page();
			for (int r = headerRow + 1; r < table.rows().size(); r++) {
				String cell = table.rows().get(r).get(column)
						.replaceAll("(?<=[a-z])\\s*\\n\\s*(?=[a-z])", "");
				String context = normalize(String.join(" ", table.rows().get(r)));
				resolve(current, cell, new Evidence(EvidenceKind.TREATMENT_TABLE, attribution,
						context.substring(0, Math.min(600, context.length()))),
						catalog, NEGATIVE.matcher(context).find(), issues);
			}
		}

		private static boolean sameColumns(List<Float> first, List<Float> second) {
			if (first.size() != second.size()) return false;
			for (int i = 0; i < first.size(); i++) if (Math.abs(first.get(i) - second.get(i)) > 5) return false;
			return true;
		}
	}

	private static boolean upperTitle(String text) {
		long letters = text.codePoints().filter(Character::isLetter).count();
		return letters > 0 && text.codePoints().filter(Character::isUpperCase).count() >= letters * .75;
	}

	private static final class MutableMapping {
		private final String name, atc;
		private final boolean reimbursed;
		private final Set<Evidence> evidence = new LinkedHashSet<>();
		MutableMapping(String name, String atc, boolean reimbursed) { this.name = name; this.atc = atc; this.reimbursed = reimbursed; }
		Mapping toDto() { return new Mapping(name, atc, reimbursed, List.copyOf(evidence)); }
	}

	private static final class ProtocolRow {
		private final String code, description, list, mfPrescription;
		private final Source indexSource;
		private final Set<Source> sources = new LinkedHashSet<>();
		private final Map<String, MutableMapping> mappings = new LinkedHashMap<>(), candidates = new LinkedHashMap<>();
		private boolean indexHasDci;
		ProtocolRow(String code, String description, String list, String mfPrescription, Source indexSource) {
			this.code = code; this.description = description; this.list = list;
			this.mfPrescription = mfPrescription; this.indexSource = indexSource;
		}
		ProtocolExtractionDto.Protocol toDto() {
			var order = Comparator.comparing((MutableMapping m) -> m.atc).thenComparing(m -> m.name);
			return new ProtocolExtractionDto.Protocol(code, description, list, mfPrescription, indexSource,
					List.copyOf(sources), mappings.values().stream().sorted(order).map(MutableMapping::toDto).toList(),
					candidates.entrySet().stream().filter(e -> !mappings.containsKey(e.getKey()))
							.map(Map.Entry::getValue).sorted(order).map(MutableMapping::toDto).toList());
		}
		boolean group() {
			return !indexHasDci || normalize(description).matches(".*(?:PROTOCOL|TRATAMENT|TERAPI|BOALA|CANCER|SCLEROZA|DIABET|ARTRITA|"
					+ "PSORIAZIS|EPILEPS|HIPERTENSIUNE|HEPATIT|INSUFICIENT|HEMOFILI|OSTEOPOROZ|VASCULIT|LUPUS).*");
		}
	}
}
