package net.talaatharb.healthcatalog.service.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.Mapping;

/**
 * Opt-in regression against the official PDFs, which are intentionally not bundled in the repository.
 */
class ProtocolExtractionRealPdfIT {
	@Test
	void processesOfficialSources() throws Exception {
		assumeTrue(System.getProperty("protocol.index") != null, "Supply protocol.* paths to run the official PDF regression");
		var mapper = new ObjectMapper().findAndRegisterModules();
		var service = new ProtocolExtractionService(mapper);
		var request = new ProtocolExtractionRequest(
				source("protocol.index", "lista-protocoalelor-terapeutice-OCT-2026-TOATE.pdf"),
				List.of(source("protocol.detail-a", "A-C_2026.pdf"),
						source("protocol.detail-d", "D-L_2026.pdf"), source("protocol.detail-m", "M-V_2026.pdf")),
				Path.of(required("protocol.catalog")), LocalDate.parse(required("protocol.catalog-date")));
		var result = service.process(request);
		if (System.getProperty("protocol.output") != null) {
			service.writeJson(result, Path.of(System.getProperty("protocol.output")));
		}
		if (System.getProperty("protocol.reference") != null) compare(result, mapper);
		assertEquals(Set.of("J02AC03"), atcs(result, "J012B"));
		assertEquals(Set.of("A10BD10"), atcs(result, "A10BD10"));
		assertEquals(Set.of("L03AB07", "L03AB08", "L03AB13", "L03AX13",
				"L04AA23", "L04AA31", "L04AA34", "L04AA40", "L04AA42",
				"L04AE01", "L04AE02", "L04AG08", "L04AG12", "L04AX07"), atcs(result, "L002G"));
		assertEquals(Set.of("B01AB04", "B01AB05", "B01AB06", "B01AB08", "B01AB10",
				"B01AX05", "B01AF01", "B01AF02", "B01AE07"), atcs(result, "B008D"));
		assertEquals(Set.of("D11AH05"), atcs(result, "D11AH05-A"));
	}

	private static ProtocolExtractionRequest.Pdf source(String property, String filename) {
		return new ProtocolExtractionRequest.Pdf(Path.of(required(property)),
				URI.create("https://cnas.ro/wp-content/uploads/2026/10/" + filename));
	}

	private static String required(String property) {
		String value = System.getProperty(property);
		if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing test property: " + property);
		return value;
	}

	private static Set<String> atcs(ProtocolExtractionDto result, String code) {
		return result.protocols().stream().filter(p -> p.code().equals(code)).findFirst().orElseThrow()
				.mappings().stream().map(Mapping::atc).collect(Collectors.toSet());
	}

	private static void compare(ProtocolExtractionDto result, ObjectMapper mapper) throws Exception {
		Map<String, Set<String>> reference = new HashMap<>();
		for (String line : Files.readAllLines(Path.of(required("protocol.reference")))) {
			if (line.isBlank()) continue;
			var record = mapper.readTree(line.replaceFirst("^\uFEFF", ""));
			var atcs = ProtocolNames.ATC.matcher(ProtocolNames.normalize(record.path("atcCode").asText()));
			var values = reference.computeIfAbsent(ProtocolNames.normalize(record.path("code").asText()), ignored -> new HashSet<>());
			while (atcs.find()) values.add(atcs.group());
		}
		Map<String, Set<String>> predictions = result.protocols().stream().collect(Collectors.toMap(
				ProtocolExtractionDto.Protocol::code,
				p -> p.mappings().stream().map(Mapping::atc).collect(Collectors.toSet())));
		printMetrics("Original reference", predictions, reference);
		if (System.getProperty("protocol.atc-history") != null) {
			Map<String, String> replacements = new HashMap<>();
			for (var entry : mapper.readTree(Path.of(required("protocol.atc-history")).toFile()).path("atcAlterations")) {
				replacements.put(entry.path("previous").asText(), entry.path("current").asText());
			}
			printMetrics("WHO-normalized reference", modernized(predictions, replacements), modernized(reference, replacements));
		}
	}

	private static Map<String, Set<String>> modernized(Map<String, Set<String>> records, Map<String, String> replacements) {
		Map<String, Set<String>> result = new HashMap<>();
		records.forEach((code, atcs) -> result.put(code, atcs.stream().map(atc -> {
			var seen = new HashSet<String>();
			while (replacements.containsKey(atc)) {
				if (!seen.add(atc)) throw new IllegalArgumentException("Circular ATC history");
				atc = replacements.get(atc);
			}
			return atc;
		}).collect(Collectors.toSet())));
		return result;
	}

	private static void printMetrics(String label, Map<String, Set<String>> predictions, Map<String, Set<String>> reference) {
		var common = new HashSet<>(predictions.keySet());
		common.retainAll(reference.keySet());
		int exact = 0, hits = 0, predicted = 0, expected = 0;
		for (String code : common) {
			var intersection = new HashSet<>(predictions.get(code));
			intersection.retainAll(reference.get(code));
			hits += intersection.size(); predicted += predictions.get(code).size(); expected += reference.get(code).size();
			if (predictions.get(code).equals(reference.get(code))) exact++;
		}
		System.out.printf("%s: exact %d/%d, precision %.1f%%, recall %.1f%% (%d/%d reference pairs; %d predictions)%n",
				label, exact, common.size(), 100.0 * hits / predicted, 100.0 * hits / expected, hits, expected, predicted);
	}
}
