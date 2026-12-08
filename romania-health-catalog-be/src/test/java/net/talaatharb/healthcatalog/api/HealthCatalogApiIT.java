package net.talaatharb.healthcatalog.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

import net.talaatharb.healthcatalog.config.UploadSecretVerifier;
import net.talaatharb.healthcatalog.constants.ApiConstants;
import net.talaatharb.healthcatalog.model.DrugEntity;
import net.talaatharb.healthcatalog.model.HealthCatalogVersionEntity;
import net.talaatharb.healthcatalog.repository.DrugRepository;
import net.talaatharb.healthcatalog.repository.HealthCatalogVersionRepository;
import net.talaatharb.healthcatalog.utils.FileUtils;

class HealthCatalogApiIT extends AbstractAPIIT{

	@Autowired
	private HealthCatalogVersionRepository versions;

	@Autowired
	private DrugRepository drugs;

	@Test
	@Transactional
	void testSearchForDrugs_UsesNewestIssueDateAndPreservesSearchPagingAndSorting() throws Exception {
		var latest = saveVersion("2099-02-01T00:00:00Z");
		var older = saveVersion("2099-01-01T00:00:00Z");
		saveDrug(older, "Vero old", false);
		saveDrug(latest, "Vero A", false);
		var expected = saveDrug(latest, "Vero B", false);
		saveDrug(latest, "Vero C", false);
		saveDrug(latest, "Vero expired", true);
		saveDrug(latest, "Other", false);

		mvc.perform(get(ApiConstants.API_V1 + "/drugs").param("searchTerm", "VeRo")
				.param("page", "1").param("size", "1").param("sort", "name,desc"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content.length()").value(1))
				.andExpect(jsonPath("$.content[0].id").value(expected.getId().toString()))
				.andExpect(jsonPath("$.totalElements").value(3))
				.andExpect(jsonPath("$.number").value(1))
				.andExpect(jsonPath("$.size").value(1));

		String versionResponse = mvc.perform(get(ApiConstants.API_V1 + "/versions/" + latest.getId() + "/drugs")
				.param("searchTerm", "vero").param("page", "0").param("size", "7")
				.param("sort", "updateDate,desc"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		mvc.perform(get(ApiConstants.API_V1 + "/drugs").param("searchTerm", "vero")
				.param("page", "0").param("size", "7").param("sort", "updateDate,desc"))
				.andExpect(status().isOk()).andExpect(MockMvcResultMatchers.content().json(versionResponse));
	}

	@Test
	@Transactional
	void testSearchForDrugs_DoesNotFallBackToOlderVersion() throws Exception {
		var older = saveVersion("2099-01-01T00:00:00Z");
		saveDrug(older, "Vero old", false);
		saveVersion("2099-02-01T00:00:00Z");

		mvc.perform(get(ApiConstants.API_V1 + "/drugs").param("searchTerm", "vero"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content").isEmpty())
				.andExpect(jsonPath("$.totalElements").value(0));
	}

	private HealthCatalogVersionEntity saveVersion(String issueDate) {
		var version = new HealthCatalogVersionEntity();
		version.setId(UUID.randomUUID());
		version.setIssueDate(Instant.parse(issueDate));
		return versions.save(version);
	}

	private DrugEntity saveDrug(HealthCatalogVersionEntity version, String name, boolean expired) {
		var drug = new DrugEntity();
		drug.setId(UUID.randomUUID());
		drug.setVersion(version);
		drug.setName(name);
		drug.setCode(name);
		if (expired) {
			drug.setValidTo(Date.from(Instant.parse("2099-01-01T00:00:00Z")));
		}
		return drugs.save(drug);
	}

	@Test
	void testCallVersionsAPI() throws Exception {
		final ResultActions result = mvc.perform(get(ApiConstants.VERSIONS_API_V1).accept(MediaType.APPLICATION_JSON));

		result.andExpect(MockMvcResultMatchers.status().is(200));
	}

	@Test
	void testUploadFile() throws Exception {
		// Load the Sample.zip file from resources
		InputStream inputStream = getClass().getClassLoader().getResourceAsStream("Sample.zip");
		MockMultipartFile file = new MockMultipartFile(
			"file", 
			"Sample.zip", 
			"application/zip", 
			inputStream
		);

		final ResultActions result = mvc.perform(
			multipart(ApiConstants.VERSIONS_API_V1)
				.file(file).header(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET)
		);

		result.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").exists())
			.andExpect(jsonPath("$.issueDate").exists());
	}

	@Test
	void testUploadFile_WithSecretAsQueryParameter() throws Exception {
		mvc.perform(multipart(ApiConstants.VERSIONS_API_V1).file(sampleZip())
				.queryParam(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").exists());
	}

	@Test
	void testUploadFile_WithoutSecret_IsForbidden() throws Exception {
		mvc.perform(multipart(ApiConstants.VERSIONS_API_V1).file(sampleZip()))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.detail").value("Missing or invalid upload secret"));
	}

	@Test
	void testUploadFile_WithWrongSecret_IsForbidden() throws Exception {
		mvc.perform(multipart(ApiConstants.VERSIONS_API_V1).file(sampleZip())
				.header(UploadSecretVerifier.UPLOAD_SECRET, "wrong"))
			.andExpect(status().isForbidden());
	}

	@Test
	void testUploadFile_WithWrongSecretHeader_IgnoresValidQueryParameter() throws Exception {
		mvc.perform(multipart(ApiConstants.VERSIONS_API_V1).file(sampleZip())
				.header(UploadSecretVerifier.UPLOAD_SECRET, "wrong")
				.queryParam(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET))
			.andExpect(status().isForbidden());
	}

	@Test
	void testUploadFile_WithoutSecret_DoesNotStoreVersion() throws Exception {
		String before = mvc.perform(get(ApiConstants.VERSIONS_API_V1)).andReturn().getResponse().getContentAsString();

		mvc.perform(multipart(ApiConstants.VERSIONS_API_V1).file(sampleZip())).andExpect(status().isForbidden());

		mvc.perform(get(ApiConstants.VERSIONS_API_V1))
			.andExpect(MockMvcResultMatchers.content().json(before));
	}

	private MockMultipartFile sampleZip() throws IOException {
		return new MockMultipartFile("file", "Sample.zip", "application/zip",
				getClass().getClassLoader().getResourceAsStream("Sample.zip"));
	}

	@Test
	void testUploadFile_WithEmptyZip_ShouldFail() throws Exception {
		// Load the empty.zip file from resources
		InputStream inputStream = getClass().getClassLoader().getResourceAsStream("empty.zip");
		MockMultipartFile file = new MockMultipartFile(
			"file", 
			"empty.zip", 
			"application/zip", 
			inputStream
		);

		final ResultActions result = mvc.perform(
			multipart(ApiConstants.VERSIONS_API_V1)
				.file(file).header(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET)
		);

		result.andExpect(status().isBadRequest());
	}

	@Test
	void testSearchForDrugs() throws Exception {
		// First upload a catalog
		InputStream inputStream = getClass().getClassLoader().getResourceAsStream("Sample.zip");
		MockMultipartFile file = new MockMultipartFile(
			"file", 
			"Sample.zip", 
			"application/zip", 
			inputStream
		);

		final ResultActions uploadResult = mvc.perform(
			multipart(ApiConstants.VERSIONS_API_V1)
				.file(file).header(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET)
		);

		String responseContent = uploadResult.andReturn().getResponse().getContentAsString();
		String versionId = objectMapper.readTree(responseContent).get("id").asText();

		// Now search for drugs
		final ResultActions result = mvc.perform(
			get(ApiConstants.API_V1 + "/versions/" + versionId + "/drugs")
				.param("searchTerm", "paracetamol")
				.param("page", "0")
				.param("size", "10")
				.accept(MediaType.APPLICATION_JSON)
		);

		result.andExpect(status().isOk())
			.andExpect(jsonPath("$.content").isArray())
			.andExpect(jsonPath("$.pageable").exists())
			.andExpect(jsonPath("$.totalElements").exists());
	}

	@Test
	void testSearchForDrugs_WithInvalidVersionId_ReturnsEmptyResult() throws Exception {
		UUID randomVersionId = UUID.randomUUID();

		// The service doesn't validate if version exists, it just returns empty results
		final ResultActions result = mvc.perform(
			get(ApiConstants.API_V1 + "/versions/" + randomVersionId + "/drugs")
				.param("searchTerm", "paracetamol")
				.param("page", "0")
				.param("size", "10")
				.accept(MediaType.APPLICATION_JSON)
		);

		result.andExpect(status().isOk())
			.andExpect(jsonPath("$.content").isArray())
			.andExpect(jsonPath("$.content").isEmpty())
			.andExpect(jsonPath("$.totalElements").value(0));
	}

	@Test
	void testGetDrug() throws Exception {
		// First upload a catalog
		InputStream inputStream = getClass().getClassLoader().getResourceAsStream("Sample.zip");
		MockMultipartFile file = new MockMultipartFile(
			"file", 
			"Sample.zip", 
			"application/zip", 
			inputStream
		);

		mvc.perform(
			multipart(ApiConstants.VERSIONS_API_V1)
				.file(file).header(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET)
		);

		// Search for a drug to get a valid drug ID
		String responseContent = mvc.perform(
			get(ApiConstants.VERSIONS_API_V1)
				.accept(MediaType.APPLICATION_JSON)
		).andReturn().getResponse().getContentAsString();

		String versionId = objectMapper.readTree(responseContent).get(0).get("id").asText();

		String searchResponse = mvc.perform(
			get(ApiConstants.API_V1 + "/versions/" + versionId + "/drugs")
				.param("searchTerm", "")
				.param("page", "0")
				.param("size", "1")
				.accept(MediaType.APPLICATION_JSON)
		).andReturn().getResponse().getContentAsString();

		String drugId = objectMapper.readTree(searchResponse)
			.get("content").get(0).get("id").asText();

		// Now get the specific drug
		final ResultActions result = mvc.perform(
			get(ApiConstants.API_V1 + "/drugs/" + drugId)
				.accept(MediaType.APPLICATION_JSON)
		);

		result.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(drugId))
			.andExpect(jsonPath("$.code").exists())
			.andExpect(jsonPath("$.name").exists());
	}

	@Test
	void testGetDrug_WithInvalidDrugId_ShouldFail() throws Exception {
		UUID randomDrugId = UUID.randomUUID();

		final ResultActions result = mvc.perform(
			get(ApiConstants.API_V1 + "/drugs/" + randomDrugId)
				.accept(MediaType.APPLICATION_JSON)
		);

		result.andExpect(status().is4xxClientError());
	}


	@Test
	void testGetDrugDetails() throws Exception {
		InputStream inputStream = getClass().getClassLoader().getResourceAsStream("Sample.zip");
		MockMultipartFile file = new MockMultipartFile("file", "Sample.zip", "application/zip", inputStream);
		final ResultActions uploadResult = mvc.perform(multipart(ApiConstants.VERSIONS_API_V1).file(file)
				.header(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET));
		String versionId = objectMapper.readTree(uploadResult.andReturn().getResponse().getContentAsString())
				.get("id").asText();

		String drugs = mvc.perform(get(ApiConstants.API_V1 + "/versions/" + versionId + "/drugs")
				.param("searchTerm", "").param("page", "0").param("size", "1").accept(MediaType.APPLICATION_JSON))
				.andReturn().getResponse().getContentAsString();
		String drugId = objectMapper.readTree(drugs).get("content").get(0).get("id").asText();

		mvc.perform(get(ApiConstants.API_V1 + "/drugs/" + drugId + "/details").accept(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk()).andExpect(jsonPath("$.drugId").value(drugId))
				.andExpect(jsonPath("$.restrictions").exists()).andExpect(jsonPath("$.pricing").exists())
				.andExpect(jsonPath("$.insurance").isArray()).andExpect(jsonPath("$.protocols").isArray());
	}

	@Test
	void testGetDrugDetails_UnknownDrug_IsNotFound() throws Exception {
		mvc.perform(get(ApiConstants.API_V1 + "/drugs/" + UUID.randomUUID() + "/details")
				.accept(MediaType.APPLICATION_JSON)).andExpect(status().isNotFound());
	}

	@ParameterizedTest
	@ValueSource(ints = {1, 2})
	void testGetDrugDetails_PositiveCatalogNarcoticFlag(int flag) throws Exception {
		String xml = FileUtils.readXmlFromZipResource("Sample.zip")
				.replace("isNarcotic=\"0\"", "isNarcotic=\"" + flag + "\"");
		var archive = new ByteArrayOutputStream();
		try (var zip = new ZipOutputStream(archive)) {
			zip.putNextEntry(new ZipEntry("catalog.xml"));
			zip.write(xml.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
		}
		var file = new MockMultipartFile("file", "catalog.zip", "application/zip", archive.toByteArray());
		String version = mvc.perform(multipart(ApiConstants.VERSIONS_API_V1).file(file)
				.header(UploadSecretVerifier.UPLOAD_SECRET, DEFAULT_UPLOAD_SECRET))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		String versionId = objectMapper.readTree(version).get("id").asText();
		String drugs = mvc.perform(get(ApiConstants.API_V1 + "/versions/" + versionId + "/drugs")
				.param("searchTerm", "").param("size", "1"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String drugId = objectMapper.readTree(drugs).get("content").get(0).get("id").asText();
		mvc.perform(get(ApiConstants.API_V1 + "/drugs/" + drugId))
				.andExpect(status().isOk()).andExpect(jsonPath("$.isNarcotic").value(flag));
		mvc.perform(get(ApiConstants.API_V1 + "/drugs/" + drugId + "/details"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.restrictions.narcotic").value(true))
				.andExpect(jsonPath("$.insurance").isArray());
	}
}
