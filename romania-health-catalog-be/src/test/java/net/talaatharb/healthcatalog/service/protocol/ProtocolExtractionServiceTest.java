package net.talaatharb.healthcatalog.service.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.EvidenceKind;
import net.talaatharb.healthcatalog.dto.ProtocolExtractionDto.Mapping;

class ProtocolExtractionServiceTest {
	@TempDir Path temp;
	private final ProtocolExtractionService service = new ProtocolExtractionService(new ObjectMapper().findAndRegisterModules());

	@Test
	void invalidatesCachedTypoMatchesWhenCatalogChanges() {
		var catalog = new ProtocolCatalog();
		var date = LocalDate.of(2026, 12, 1);
		catalog.accept(false, false, "VORICONAZOLUM", "J02AC03", "B", "", "", "", "", date);
		assertTrue(catalog.matches("VORICONAZOLLUM").getFirst().typo());
		assertTrue(catalog.matches("VORICONAZOLLUM").getFirst().typo());
		catalog.accept(false, false, "VORICONAZOLXUM", "J02AC04", "B", "", "", "", "", date);
		assertTrue(catalog.matches("VORICONAZOLLUM").isEmpty());
	}

	@Test
	void resolvesCurrentSubstancesAndKeepsCombinationsAndRegimenComponentsDistinct() throws Exception {
		Path index = index(List.of(
				List.of("J012B", "VORICONAZOLUM", "C1-G10", "NU"),
				List.of("A10BD10", "COMBINATII (SAXAGLIPTINUM + METFORMINUM)", "C2-P5", "DA"),
				List.of("L01FF-L01EX", "NIVOLUMABUM + DCI CABOZANTINIBUM", "C2-P3", "NU"),
				List.of("D11AH05-A", "DUPILUMABUM", "C1-G31H", "NU"),
				List.of("G002N", "ESTRADIOLUM VALERAT + DIENOGEST", "B", "DA"),
				List.of("B03XA03M", "METOXI-POLIETILENGLICOL EPOETIN BETA", "B", "NU"),
				List.of("L01XE06", "DASATINIBUM", "C2-P3", "NU"),
				List.of("R03AL06", "COMBINATII (TIOTROPIUM+OLADATEROLUM)", "B", "NU")));
		Path detail = temp.resolve("details.pdf");
		try (var doc = new PDDocument()) {
			page(doc, List.of("Protocol terapeutic cod (J012B): DCI VORICONAZOLUM",
					"Voriconazolum este indicat pentru tratament.",
					"Protocol terapeutic cod (D11AH05-A): DCI DUPILUMABUM",
					"Dupilumabum este un anticorp care exercita o actiune inhibitorie.",
					"Dupilumabum este indicat pentru astm.",
					"Protocol terapeutic cod (L01XE06): DCI DASATINIBUM",
					"Imatinib.", "Criterii de includere:", "Dasatinibum este indicat pentru tratament.",
					"Protocol terapeutic cod (R03AL06): DCI COMBINATII (TIOTROPIUM+OLODATEROLUM)"));
			doc.save(detail.toFile());
		}
		var xml = new StringBuilder();
		active(xml, "VORICONAZOLUM", "J02AC03", "C1", "G10", "");
		active(xml, "SAXAGLIPTINUM", "A10BH03", "C2", "", "5");
		active(xml, "METFORMINUM", "A10BA02", "C2", "", "5");
		active(xml, "COMBINATII (METFORMINUM + SAXAGLIPTINUM)", "A10BD10", "C2", "", "5");
		active(xml, "COMBINATII (SAXAGLIPTINUM + DAPAGLIFLOZINUM)", "A10BD21", "C2", "", "5");
		active(xml, "NIVOLUMABUM", "L01FF01", "C2", "", "3");
		active(xml, "CABOZANTINIBUM", "L01EX07", "C2", "", "3");
		active(xml, "DUPILUMABUM", "D11AH05", "C1", "G31H", "");
		active(xml, "INHIBITOR ALFA1 PROTEINAZA UMANA", "B02AB02", "C1", "G31H", "");
		active(xml, "ESTRADIOLUM", "G03CA03", "B", "", "");
		active(xml, "ESTRADIOLUMVALERAT+DIENOGEST", "G03FA15", "B", "", "");
		active(xml, "EPOETINUM BETA", "B03XA01", "B", "", "");
		active(xml, "METHOXY POLYETHYLENE GLYCOL EPOETIN BETA", "B03XA03", "B", "", "");
		active(xml, "DASATINIBUM", "L01EA02", "C2", "", "3");
		active(xml, "IMATINIBUM", "L01EA01", "C2", "", "3");
		active(xml, "TIOTROPIUM", "R03BB04", "B", "", "");
		active(xml, "COMBINATII (TIOTROPIUM+OLODATEROLUM)", "R03AL06", "B", "", "");
		var result = service.process(request(index, detail, catalog(xml.toString())));
		assertEquals(Set.of("J02AC03"), atcs(protocol(result, "J012B")));
		assertEquals(Set.of("A10BD10"), atcs(protocol(result, "A10BD10")));
		assertEquals(Set.of("L01FF01", "L01EX07"), atcs(protocol(result, "L01FF-L01EX")));
		assertEquals(Set.of("D11AH05"), atcs(protocol(result, "D11AH05-A")));
		assertEquals(Set.of("G03FA15"), atcs(protocol(result, "G002N")));
		assertEquals(Set.of("B03XA03"), atcs(protocol(result, "B03XA03M")));
		assertEquals(Set.of("L01EA02"), atcs(protocol(result, "L01XE06")));
		assertTrue(protocol(result, "L01XE06").candidates().isEmpty());
		assertEquals(Set.of("R03AL06"), atcs(protocol(result, "R03AL06")));
		assertTrue(protocol(result, "R03AL06").candidates().stream().anyMatch(m -> m.atc().equals("R03BB04")));
	}

	@Test
	void readsBeyondThirtyFivePagesAndUsesHierarchicalProgramWithoutNextChapterContamination() throws Exception {
		Path index = index(List.of(List.of("L002G", "SCLEROZA MULTIPLA", "C2-P4", "NU"),
				List.of("G003N", "FOLLITROPINUM ALFA", "B", "NU")));
		Path detail = temp.resolve("long.pdf");
		try (var doc = new PDDocument()) {
			page(doc, List.of("Protocol terapeutic cod (L002G): SCLEROZA MULTIPLA", "Text introductiv."));
			for (int i = 0; i < 38; i++) page(doc, List.of("Continuarea protocolului."));
			page(doc, List.of("CLADRIBINA", "Indicatii terapeutice", "Cladribina este indicata in scleroza multipla.",
					"OFATUMUMABUM"));
			page(doc, List.of("Indicatii terapeutice", "Ofatumumabum este indicat in scleroza multipla."));
			page(doc, List.of("DCI FOLLITROPINUM ALFA", "I. Definitia afectiunii:", "Infertilitate."));
			page(doc, List.of(
					"Protocol terapeutic cod (L02BB04): DCI ENZALUTAMIDUM",
					"Enzalutamidum este indicat pentru tratament."));
			doc.save(detail.toFile());
		}
		var xml = new StringBuilder();
		active(xml, "CLADRIBINUM", "L04AA40", "C2", "", "4.A");
		active(xml, "CLADRIBINUM", "L01BB04", "C2", "", "3");
		active(xml, "OFATUMUMABUM", "L04AG12", "C2", "", "4.A");
		active(xml, "ENZALUTAMIDUM", "L02BB04", "C2", "", "3");
		active(xml, "FOLLITROPINUM ALFA", "G03GA05", "B", "", "");
		pack(xml, "OFATUMUMABUM", "L04AG12", "C2", "", "4.A", "");
		var result = service.process(request(index, detail, catalog(xml.toString())));
		var protocol = protocol(result, "L002G");
		assertEquals(Set.of("L04AA40", "L04AG12"), atcs(protocol));
		var ofatumumab = protocol.mappings().stream().filter(m -> m.atc().equals("L04AG12")).findFirst().orElseThrow();
		assertTrue(ofatumumab.currentlyReimbursed());
		assertTrue(ofatumumab.evidence().stream().anyMatch(e -> e.source().page() == 40));
		assertFalse(protocol.mappings().stream().anyMatch(m -> m.atc().equals("L01BB04")));
		assertEquals(42, protocol(result, "G003N").detailSources().getFirst().page());
	}

	@Test
	void continuesDrugColumnTablesAndSeparatesClinicalCoverageFromPackageAvailability() throws Exception {
		Path index = index(List.of(List.of("B008D", "TROMBOEMBOLISM VENOS", "B", "NU")));
		Path detail = temp.resolve("tables.pdf");
		float[] xs = {40, 150, 320, 440, 560};
		try (var doc = new PDDocument()) {
			var first = page(doc, List.of("Protocol terapeutic cod (B008D): TROMBOEMBOLISM VENOS"));
			table(doc, first, xs, 200, List.of(List.of("Tip HGMM", "Indicatii", "Doze", "Durata"),
					List.of("Dalteparinu\nm", "Profilaxia trombozei", "2500 UI", "7 zile"),
					List.of("Nadroparinum", "Profilaxia trombozei", "2500 UI", "7 zile")));
			var second = page(doc, List.of());
			table(doc, second, xs, 100, List.of(
					List.of("Reviparinum", "Profilaxia trombozei", "2500 UI", "7 zile"),
					List.of("Apixabanum", "Profilaxia trombozei", "5 mg", "7 zile"),
					List.of("Fondaparinu\nm", "Profilaxia trombozei", "2.5 mg", "7 zile")));
			doc.save(detail.toFile());
		}
		var xml = new StringBuilder();
		active(xml, "DALTEPARINUM", "B01AB04", "B", "", "");
		active(xml, "NADROPARINUM", "B01AB06", "B", "", "");
		active(xml, "REVIPARINUM", "B01AB08", "B", "", "");
		active(xml, "APIXABANUM", "B01AF02", "B", "", "");
		active(xml, "FONDAPARINUX SODIUM", "B01AX05", "B", "", "");
		pack(xml, "DALTEPARINUM", "B01AB04", "B", "", "", "");
		pack(xml, "APIXABANUM", "B01AF02", "B", "", "", "");
		pack(xml, "NADROPARINUM", "B01AB06", "B", "", "", "2025-01-01");
		var result = service.process(request(index, detail, catalog(xml.toString())));
		var protocol = protocol(result, "B008D");
		assertEquals(Set.of("B01AB04", "B01AB06", "B01AB08", "B01AF02", "B01AX05"), atcs(protocol));
		assertEquals(Set.of("B01AB04", "B01AF02"), protocol.mappings().stream()
				.filter(Mapping::currentlyReimbursed).map(Mapping::atc).collect(Collectors.toSet()));
		assertTrue(protocol.mappings().stream().allMatch(m -> m.evidence().stream()
				.anyMatch(e -> e.kind() == EvidenceKind.TREATMENT_TABLE)));
	}

	@Test
	void keepsAmbiguousAtcsAsCandidatesInsteadOfGuessing() throws Exception {
		Path index = index(List.of(List.of("J012B", "VORICONAZOLUM", "B", "NU"),
				List.of("G006N", "LEVONORGESTRELUM", "B", "NU"),
				List.of("L022B", "ANEMIA ONCOLOGICA", "C2-P3 (B03XA01)", "NU")));
		Path detail = temp.resolve("ambiguous.pdf");
		try (var doc = new PDDocument()) {
			page(doc, List.of("Protocol terapeutic cod (J012B): DCI VORICONAZOLUM"));
			doc.save(detail.toFile());
		}
		var xml = new StringBuilder();
		active(xml, "VORICONAZOLUM", "J02AC03", "B", "", "");
		active(xml, "LEVONORGESTRELUM", "G02BA03", "B", "", "");
		active(xml, "LEVONORGESTRELUM", "G03AC03", "B", "", "");
		active(xml, "EPOETINUM ALFA", "B03XA01", "C2", "", "3");
		active(xml, "EPOETINUM BETA", "B03XA01", "C2", "", "3");
		var result = service.process(request(index, detail, catalog(xml.toString())));
		var ambiguous = protocol(result, "G006N");
		assertTrue(ambiguous.mappings().isEmpty());
		assertEquals(2, ambiguous.candidates().size());
		assertTrue(result.issues().stream().anyMatch(i -> i.protocolCode().equals("G006N")
				&& i.message().contains("Ambiguous")));
		assertTrue(protocol(result, "L022B").mappings().isEmpty());
		assertEquals(2, protocol(result, "L022B").candidates().size());
	}

	@Test
	void rejectsDtdAndAmbiguousZipInputs() throws Exception {
		Path xml = temp.resolve("dtd.xml");
		Files.writeString(xml, "<!DOCTYPE Catalogues [<!ENTITY x SYSTEM 'file:///missing'>]><Catalogues/>");
		assertThrows(IllegalArgumentException.class, () -> ProtocolCatalog.read(xml, LocalDate.now()));
		Path zip = temp.resolve("ambiguous.zip");
		try (var output = new ZipOutputStream(Files.newOutputStream(zip))) {
			for (String name : List.of("one.xml", "two.xml")) {
				output.putNextEntry(new ZipEntry(name));
				output.write("<Catalogues/>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
				output.closeEntry();
			}
		}
		assertThrows(IllegalArgumentException.class, () -> ProtocolCatalog.read(zip, LocalDate.now()));
	}

	@Test
	void exportsJsonWithoutReplacingAnExistingFile() throws Exception {
		Path output = temp.resolve("protocols.json");
		var result = new ProtocolExtractionDto(LocalDate.of(2026, 12, 1), List.of(), List.of());
		service.writeJson(result, output);
		assertTrue(new ObjectMapper().readTree(output.toFile()).has("protocols"));
		assertEquals("2026-12-01", new ObjectMapper().readTree(output.toFile()).path("catalogDate").asText());
		String original = Files.readString(output);
		assertThrows(IOException.class, () -> service.writeJson(result, output));
		assertEquals(original, Files.readString(output));
		try (var files = Files.list(temp)) {
			assertEquals(List.of(output), files.toList());
		}
	}

	private ProtocolExtractionRequest request(Path index, Path details, Path catalog) {
		return new ProtocolExtractionRequest(
				new ProtocolExtractionRequest.Pdf(index, URI.create("https://cnas.ro/index.pdf")),
				List.of(new ProtocolExtractionRequest.Pdf(details, URI.create("https://cnas.ro/details.pdf"))),
				catalog, LocalDate.of(2026, 12, 1));
	}

	private Path catalog(String entries) throws IOException {
		Path file = temp.resolve("catalog.xml");
		Files.writeString(file, "<Catalogues xmlns=\"http://www.cnas.ro/siui/2.0\">" + entries + "</Catalogues>");
		return file;
	}

	private static void active(StringBuilder xml, String name, String atc, String list, String disease, String program) {
		xml.append("<CopaymentListActiveSubst activeSubstance=\"").append(name).append("\" aTC=\"")
				.append(atc).append("\" copaymentListType=\"").append(list).append("\" diseasecategory=\"")
				.append(disease).append("\" nhpCode=\"").append(program).append("\"/>");
	}

	private static void pack(StringBuilder xml, String name, String atc, String list, String disease,
			String program, String end) {
		xml.append("<CopaymentListDrug hgDci=\"").append(name).append("\" hgAtc=\"").append(atc)
				.append("\" copaymentListType=\"").append(list).append("\" diseaseCode=\"").append(disease)
				.append("\" nhpCode=\"").append(program).append("\" validFrom=\"2020-01-01\" validTo=\"")
				.append(end).append("\"/>");
	}

	private Path index(List<List<String>> rows) throws IOException {
		Path file = temp.resolve("index.pdf");
		try (var doc = new PDDocument()) {
			var page = new PDPage(new PDRectangle(792, 612));
			doc.addPage(page);
			var data = new java.util.ArrayList<List<String>>();
			data.add(List.of("COD PROTOCOL", "DENUMIRE", "sublista/cod boala/cod P", "continuare prescriere"));
			data.addAll(rows);
			table(doc, page, new float[] {40, 130, 440, 560, 760}, 60, data);
			doc.save(file.toFile());
		}
		return file;
	}

	private static PDPage page(PDDocument doc, List<String> lines) throws IOException {
		var page = new PDPage(PDRectangle.A4);
		doc.addPage(page);
		try (var content = new PDPageContentStream(doc, page)) {
			content.beginText();
			content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
			content.newLineAtOffset(40, page.getMediaBox().getHeight() - 50);
			for (String line : lines) {
				content.showText(line);
				content.newLineAtOffset(0, -18);
			}
			content.endText();
		}
		return page;
	}

	private static void table(PDDocument doc, PDPage page, float[] xs, float top, List<List<String>> rows) throws IOException {
		float height = page.getMediaBox().getHeight(), rowHeight = 32;
		try (var content = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true)) {
			for (float x : xs) {
				content.moveTo(x, height - top);
				content.lineTo(x, height - top - rows.size() * rowHeight);
			}
			for (int row = 0; row <= rows.size(); row++) {
				content.moveTo(xs[0], height - top - row * rowHeight);
				content.lineTo(xs[xs.length - 1], height - top - row * rowHeight);
			}
			content.stroke();
			for (int row = 0; row < rows.size(); row++) {
				for (int col = 0; col < rows.get(row).size(); col++) {
					content.beginText();
					content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 6);
					content.newLineAtOffset(xs[col] + 3, height - top - row * rowHeight - 12);
					for (String line : rows.get(row).get(col).split("\n")) {
						content.showText(line);
						content.newLineAtOffset(0, -9);
					}
					content.endText();
				}
			}
		}
	}

	private static ProtocolExtractionDto.Protocol protocol(ProtocolExtractionDto result, String code) {
		return result.protocols().stream().filter(r -> r.code().equals(code)).findFirst().orElseThrow();
	}

	private static Set<String> atcs(ProtocolExtractionDto.Protocol protocol) {
		return protocol.mappings().stream().map(Mapping::atc).collect(Collectors.toSet());
	}
}
