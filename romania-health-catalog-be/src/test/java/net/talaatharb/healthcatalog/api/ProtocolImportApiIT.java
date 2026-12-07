package net.talaatharb.healthcatalog.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;

import net.talaatharb.healthcatalog.dto.ProtocolImportRequestDto;
import net.talaatharb.healthcatalog.model.CatalogItemEntity;
import net.talaatharb.healthcatalog.model.CatalogItemType;
import net.talaatharb.healthcatalog.model.DrugEntity;
import net.talaatharb.healthcatalog.model.HealthCatalogVersionEntity;
import net.talaatharb.healthcatalog.repository.CatalogItemRepository;
import net.talaatharb.healthcatalog.repository.DrugRepository;
import net.talaatharb.healthcatalog.repository.GlobalProtocolMappingRepository;
import net.talaatharb.healthcatalog.repository.GlobalProtocolRepository;
import net.talaatharb.healthcatalog.repository.HealthCatalogVersionRepository;
import net.talaatharb.healthcatalog.repository.ProtocolDatasetRepository;
import net.talaatharb.healthcatalog.service.CatalogUrlImporter;

class ProtocolImportApiIT extends AbstractAPIIT {
	private static final String ENDPOINT = "/api/v1/protocol-imports";
	private static final String INDEX = "https://cnas.ro/index.pdf";
	private static final String DETAILS = "https://cnas.ro/details.pdf";

	@MockitoBean private CatalogUrlImporter downloader;
	@MockitoSpyBean private GlobalProtocolMappingRepository mappings;
	@Autowired private GlobalProtocolRepository protocols;
	@Autowired private ProtocolDatasetRepository datasets;
	@Autowired private HealthCatalogVersionRepository versions;
	@Autowired private CatalogItemRepository items;
	@Autowired private DrugRepository drugs;
	@Autowired private PlatformTransactionManager transactionManager;
	private final List<UUID> ownedVersions = new ArrayList<>();

	@AfterEach
	void clearTestDataset() {
		mappings.deleteAllInBatch();
		protocols.deleteAllInBatch();
		datasets.deleteAllInBatch();
		new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
			for (UUID id : ownedVersions) {
				items.deleteAllByVersionId(id);
				versions.deleteById(id);
			}
		});
	}

	@Test
	void stagesProcessesAndAtomicallyReplacesGlobalMappingsWithoutWaitingForDownload() throws Exception {
		var version = version();
		var oldVersion = version();
		active(version, "VORICONAZOLUM", "J02AC03");
		active(version, "SAXAGLIPTINUM + METFORMINUM", "A10BD10");
		active(version, "SAXAGLIPTINUM", "A10BH03");
		active(version, "EPOETINUM ALFA", "B03XA01");
		active(version, "EPOETINUM BETA", "B03XA01");
		var pack = new CatalogItemEntity();
		pack.setVersion(version);
		pack.setType(CatalogItemType.COPAYMENT_LIST_DRUG);
		pack.setDetails(Map.of("hgDci", "VORICONAZOLUM", "hgAtc", "J02AC03", "copaymentListType", "B",
				"validFrom", "2026-01-01", "validTo", "2026-12-31"));
		items.save(pack);
		var voriconazole = drug(version, "VORICONAZOLUM", "J02AC03");
		pack.setName(voriconazole.getCode());
		pack.setCode("B");
		items.save(pack);
		var oldVoriconazole = drug(oldVersion, "VORICONAZOLUM", "J012B");
		var unrelated = drug(version, "ANOTHER SUBSTANCE", "J02AC03");
		var combination = drug(version, "METFORMINUM + SAXAGLIPTINUM", "A10BD10");
		var genericCombination = drug(version, "COMBINATII", "A10BD10");
		var combinationPack = new CatalogItemEntity();
		combinationPack.setVersion(version);
		combinationPack.setName(genericCombination.getCode());
		combinationPack.setCode("B");
		combinationPack.setType(CatalogItemType.COPAYMENT_LIST_DRUG);
		combinationPack.setDetails(Map.of("hgDci", "SAXAGLIPTINUM + METFORMINUM", "hgAtc", "A10BD10",
				"copaymentListType", "B"));
		items.save(combinationPack);
		var standalone = drug(version, "SAXAGLIPTINUM", "A10BH03");
		var candidateOnly = drug(version, "EPOETINUM ALFA", "B03XA01");
		var legacy = new CatalogItemEntity();
		legacy.setVersion(version);
		legacy.setType(CatalogItemType.COPAYMENT_LIST_PROTOCOL_THERAPEUTIC);
		legacy.setDetails(Map.of("atc", "J02AC03", "codeProtocolTherap", "LEGACY"));
		items.save(legacy);
		allowUrls();
		var release = new CountDownLatch(1);
		var staged = new ArrayList<Path>();
		byte[] index = pdf(true, List.of(
				List.of("J012B", "VORICONAZOLUM", "B", "NU"),
				List.of("X001", "VORICONAZOLUM", "B", "NU"),
				List.of("X002", "COMBINATII (SAXAGLIPTINUM + METFORMINUM)", "B", "NU"),
				List.of("X003", "ANEMIA", "B (B03XA01)", "NU")));
		byte[] details = pdf(false, List.of());
		doAnswer(call -> {
			String url = call.getArgument(0);
			Path file = call.getArgument(1);
			staged.add(file);
			if (url.equals(INDEX) && !release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test download not released");
			Files.write(file, url.equals(INDEX) ? index : details);
			return null;
		}).when(downloader).downloadFile(anyString(), any(Path.class), anyLong(), any(Duration.class));
		var request = request(version.getId(), INDEX);
		String id;
		try {
			id = submit(request);
			mvc.perform(get(ENDPOINT + "/" + id).header("uploadSecret", DEFAULT_UPLOAD_SECRET))
					.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RUNNING"));
			mvc.perform(get(ENDPOINT + "/" + id + "/result").header("uploadSecret", DEFAULT_UPLOAD_SECRET))
					.andExpect(status().isConflict());
			mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(json(request))
					.header("uploadSecret", DEFAULT_UPLOAD_SECRET)).andExpect(status().isConflict());
			mvc.perform(get("/api/v1/protocols/sources")).andExpect(jsonPath("$.installed").value(false));
		} finally {
			release.countDown();
		}
		assertEquals("SUCCEEDED", await(id).path("status").asText());
		assertEquals(List.of("J012B", "X001"), codes(voriconazole));
		assertEquals(List.of("J012B", "X001"), codes(oldVoriconazole));
		assertTrue(codes(unrelated).isEmpty());
		assertTrue(codes(standalone).isEmpty());
		assertTrue(codes(candidateOnly).isEmpty());
		assertEquals(List.of("X002"), codes(combination));
		assertEquals(List.of("X002"), codes(genericCombination));
		mvc.perform(get(ENDPOINT + "/" + id + "/result").header("uploadSecret", DEFAULT_UPLOAD_SECRET))
				.andExpect(status().isOk()).andExpect(header().string("Content-Disposition", "attachment; filename=\"protocol-" + id + ".json\""))
				.andExpect(jsonPath("$.catalogDate").value("2026-12-01"))
				.andExpect(jsonPath("$.protocols[0].atcCode").value("J02AC03"))
				.andExpect(jsonPath("$.protocols[3].candidates.length()").value(2))
				.andExpect(jsonPath("$.protocols[0].detailSources[0].url").value(DETAILS));
		mvc.perform(get("/api/v1/drugs/" + voriconazole.getId() + "/details"))
				.andExpect(jsonPath("$.protocols[0].mappings[0].activeSubstance").value("VORICONAZOLUM"))
				.andExpect(jsonPath("$.protocols[0].mappings[0].currentlyReimbursed").value(true))
				.andExpect(jsonPath("$.protocols[0].indexSource.page").value(1));

		byte[] replacement = pdf(true, List.of(List.of("J012B", "VORICONAZOLUM", "B", "NU")));
		doAnswer(call -> {
			Path file = call.getArgument(1);
			staged.add(file);
			Files.write(file, call.<String>getArgument(0).equals(DETAILS) ? details : replacement);
			return null;
		}).when(downloader).downloadFile(anyString(), any(Path.class), anyLong(), any(Duration.class));
		String secondIndex = "https://cnas.ro/replacement-index.pdf";
		assertEquals("SUCCEEDED", await(submit(request(version.getId(), secondIndex))).path("status").asText());
		assertEquals(List.of("J012B"), codes(oldVoriconazole));
		assertTrue(codes(combination).isEmpty());
		assertTrue(codes(genericCombination).isEmpty());

		doThrow(new DataIntegrityViolationException("Simulated mapping save failure")).when(mappings).saveAll(any());
		var failed = await(submit(request(version.getId(), INDEX)));
		assertEquals("FAILED", failed.path("status").asText());
		assertFalse(failed.path("error").asText().isBlank());
		assertEquals(List.of("J012B"), codes(voriconazole));
		mvc.perform(get("/api/v1/protocols/sources")).andExpect(status().isOk())
				.andExpect(jsonPath("$.indexUrl").value(secondIndex)).andExpect(jsonPath("$.mappingCount").value(1));
		for (Path path : staged) {
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
			while (Files.exists(path) && System.nanoTime() < deadline) Thread.sleep(10);
			assertFalse(Files.exists(path));
			assertFalse(Files.exists(path.getParent()));
		}
	}

	@Test
	void validatesInputAndProtectsSubmissionsStatusAndResults() throws Exception {
		var version = version();
		allowUrls();
		var request = request(version.getId(), INDEX);
		mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(json(request))).andExpect(status().isForbidden());
		String oversized = " ".repeat(128 * 1024) + json(request);
		mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(oversized))
				.andExpect(status().isForbidden());
		mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(oversized)
				.header("uploadSecret", DEFAULT_UPLOAD_SECRET)).andExpect(status().isPayloadTooLarge());
		for (String suffix : List.of("", "/result")) {
			mvc.perform(get(ENDPOINT + "/" + UUID.randomUUID() + suffix)).andExpect(status().isForbidden());
			mvc.perform(get(ENDPOINT + "/" + UUID.randomUUID() + suffix).header("uploadSecret", DEFAULT_UPLOAD_SECRET))
					.andExpect(status().isNotFound());
		}
		mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(json(request(version.getId(), "https://localhost/private")))
				.header("uploadSecret", DEFAULT_UPLOAD_SECRET)).andExpect(status().isBadRequest());
		mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON)
				.content(json(new ProtocolImportRequestDto(version.getId(), LocalDate.now(), INDEX, List.of(INDEX))))
				.header("uploadSecret", DEFAULT_UPLOAD_SECRET)).andExpect(status().isBadRequest());
		mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON)
				.content(json(new ProtocolImportRequestDto(version.getId(), LocalDate.now(), INDEX, List.of())))
				.header("uploadSecret", DEFAULT_UPLOAD_SECRET)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").isNotEmpty());
		mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(json(request(UUID.randomUUID(), INDEX)))
				.header("uploadSecret", DEFAULT_UPLOAD_SECRET)).andExpect(status().isNotFound());
		verify(downloader, never()).downloadFile(anyString(), any(Path.class), anyLong(), any(Duration.class));
	}

	private void allowUrls() {
		var validator = new CatalogUrlImporter(List.of("cnas.ro"));
		doAnswer(call -> { validator.validateUrl(call.getArgument(0)); return null; }).when(downloader).validateUrl(anyString());
	}

	private HealthCatalogVersionEntity version() {
		var version = new HealthCatalogVersionEntity();
		version.setId(UUID.randomUUID());
		version.setIssueDate(Instant.now());
		ownedVersions.add(version.getId());
		return versions.save(version);
	}

	private void active(HealthCatalogVersionEntity version, String name, String atc) {
		var item = new CatalogItemEntity();
		item.setVersion(version); item.setType(CatalogItemType.COPAYMENT_LIST_ACTIVE_SUBSTANCE);
		item.setName(name); item.setCode("B");
		item.setDetails(Map.of("activeSubstance", name, "atc", atc, "copaymentListType", "B"));
		items.save(item);
	}

	private DrugEntity drug(HealthCatalogVersionEntity version, String name, String atc) {
		var drug = new DrugEntity();
		drug.setId(UUID.randomUUID());
		drug.setVersion(version); drug.setName(name); drug.setActiveSubstance(name);
		drug.setCode(UUID.randomUUID().toString()); drug.setAtc(atc);
		return drugs.save(drug);
	}

	private ProtocolImportRequestDto request(UUID version, String index) {
		return new ProtocolImportRequestDto(version, LocalDate.of(2026, 12, 1), index, List.of(DETAILS));
	}

	private String json(Object value) throws Exception {
		return objectMapper.writer().without(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).writeValueAsString(value);
	}

	private String submit(ProtocolImportRequestDto request) throws Exception {
		var response = mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content(json(request))
				.header("uploadSecret", DEFAULT_UPLOAD_SECRET)).andExpect(status().isAccepted())
				.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(response).path("id").asText();
	}

	private JsonNode await(String id) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		do {
			var response = mvc.perform(get(ENDPOINT + "/" + id).header("uploadSecret", DEFAULT_UPLOAD_SECRET))
					.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
			var job = objectMapper.readTree(response);
			if (!"RUNNING".equals(job.path("status").asText())) return job;
			Thread.sleep(25);
		} while (System.nanoTime() < deadline);
		throw new AssertionError("Protocol import did not finish");
	}

	private List<String> codes(DrugEntity drug) throws Exception {
		var response = mvc.perform(get("/api/v1/drugs/" + drug.getId() + "/details")).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		var result = new ArrayList<String>();
		for (var protocol : objectMapper.readTree(response).path("protocols")) result.add(protocol.path("codeProtocolTherap").asText());
		return result;
	}

	private byte[] pdf(boolean index, List<List<String>> rows) throws Exception {
		try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
			var page = new PDPage(new PDRectangle(792, 612));
			document.addPage(page);
			try (var content = new PDPageContentStream(document, page)) {
				if (index) {
					var data = new ArrayList<List<String>>();
					data.add(List.of("COD PROTOCOL", "DENUMIRE", "sublista/cod boala/cod P", "continuare prescriere"));
					data.addAll(rows);
					float[] xs = {40, 130, 440, 560, 760};
					for (float x : xs) { content.moveTo(x, 552); content.lineTo(x, 552 - data.size() * 32); }
					for (int row = 0; row <= data.size(); row++) {
						content.moveTo(xs[0], 552 - row * 32); content.lineTo(xs[4], 552 - row * 32);
					}
					content.stroke();
					for (int row = 0; row < data.size(); row++) {
						for (int col = 0; col < 4; col++) {
							content.beginText(); content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 6);
							content.newLineAtOffset(xs[col] + 3, 540 - row * 32);
							content.showText(data.get(row).get(col)); content.endText();
						}
					}
				} else {
					content.beginText(); content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
					content.newLineAtOffset(40, 552);
					content.showText("Protocol terapeutic cod (J012B): VORICONAZOLUM"); content.endText();
				}
			}
			document.save(output);
			return output.toByteArray();
		}
	}
}
