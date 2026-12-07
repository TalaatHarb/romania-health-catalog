package net.talaatharb.healthcatalog.service.protocol;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import lombok.extern.slf4j.Slf4j;
import net.talaatharb.healthcatalog.dto.ProtocolImportDto;
import net.talaatharb.healthcatalog.dto.ProtocolImportRequestDto;
import net.talaatharb.healthcatalog.model.CatalogImportEntity.Status;
import net.talaatharb.healthcatalog.model.ProtocolImportEntity;
import net.talaatharb.healthcatalog.repository.HealthCatalogVersionRepository;
import net.talaatharb.healthcatalog.repository.ProtocolImportRepository;
import net.talaatharb.healthcatalog.service.CatalogUrlImporter;

@Service
@Slf4j
public class ProtocolImportService {
	private static final long MAX_PDF_BYTES = 100L * 1024 * 1024;
	private final ProtocolImportRepository jobs;
	private final HealthCatalogVersionRepository versions;
	private final CatalogUrlImporter downloader;
	private final ProtocolCatalogSource catalog;
	private final ProtocolExtractionService extractor;
	private final ProtocolDataService data;
	private final TaskExecutor executor;
	private final AtomicBoolean busy = new AtomicBoolean();

	public ProtocolImportService(ProtocolImportRepository jobs, HealthCatalogVersionRepository versions,
			CatalogUrlImporter downloader, ProtocolCatalogSource catalog, ProtocolExtractionService extractor,
			ProtocolDataService data, @Qualifier("protocolImportExecutor") TaskExecutor executor) {
		this.jobs = jobs; this.versions = versions; this.downloader = downloader; this.catalog = catalog;
		this.extractor = extractor; this.data = data; this.executor = executor;
	}

	@EventListener(ApplicationReadyEvent.class)
	public void recoverInterruptedImports() {
		// Like catalog imports, this worker assumes the single-instance Recreate deployment.
		for (var job : jobs.findByStatus(Status.RUNNING)) {
			fail(job, "Import interrupted by a server restart. The last committed protocol dataset remains active.");
			log.warn("Marked interrupted protocol import {} as failed", job.getId());
		}
	}

	public ProtocolImportDto start(ProtocolImportRequestDto input) {
		var request = new ProtocolImportRequestDto(input.catalogVersionId(), input.catalogDate(),
				input.indexUrl().trim(), input.detailUrls().stream().map(String::trim).toList());
		var urls = new HashSet<URI>();
		var sources = new ArrayList<String>();
		sources.add(request.indexUrl()); sources.addAll(request.detailUrls());
		for (String url : sources) {
			downloader.validateUrl(url);
			if (!urls.add(URI.create(url))) throw new IllegalArgumentException("Provide each PDF URL only once");
		}
		if (!versions.existsById(request.catalogVersionId())) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Catalog version not found");
		}
		if (!busy.compareAndSet(false, true)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "A protocol import is already running");
		}
		var job = new ProtocolImportEntity();
		job.setId(UUID.randomUUID());
		job.setStatus(Status.RUNNING);
		job.setPhase("DOWNLOADING");
		try {
			var saved = jobs.save(job);
			var accepted = toDto(saved);
			try {
				executor.execute(() -> run(saved, request));
			} catch (RuntimeException ex) {
				fail(saved, "The server could not start the protocol import. Please retry.");
				log.error("Unable to schedule protocol import {}", job.getId(), ex);
				throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, saved.getError(), ex);
			}
			return accepted;
		} catch (RuntimeException ex) {
			busy.set(false);
			throw ex;
		}
	}

	public ProtocolImportDto getStatus(UUID id) {
		return toDto(job(id));
	}

	public String getResult(UUID id) {
		var job = job(id);
		if (job.getStatus() != Status.SUCCEEDED) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Protocol import has no successful result");
		}
		return job.getResultJson();
	}

	private ProtocolImportEntity job(UUID id) {
		return jobs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Protocol import not found"));
	}

	private void run(ProtocolImportEntity job, ProtocolImportRequestDto request) {
		Path directory = null;
		var staged = new ArrayList<Path>();
		try {
			log.info("Protocol import {} started: downloading index and {} detailed PDFs", job.getId(), request.detailUrls().size());
			directory = Files.createTempDirectory("protocol-import-");
			Path index = directory.resolve("index.pdf");
			staged.add(index);
			downloader.downloadFile(request.indexUrl(), index, MAX_PDF_BYTES, Duration.ofMinutes(5));
			var details = new ArrayList<ProtocolExtractionRequest.Pdf>();
			for (String url : request.detailUrls()) {
				phase(job, "DOWNLOADING " + (details.size() + 1) + "/" + request.detailUrls().size());
				log.info("Protocol import {} downloading detailed PDF {}/{}", job.getId(), details.size() + 1, request.detailUrls().size());
				Path path = directory.resolve("detail-" + details.size() + ".pdf");
				staged.add(path);
				downloader.downloadFile(url, path, MAX_PDF_BYTES, Duration.ofMinutes(5));
				details.add(new ProtocolExtractionRequest.Pdf(path, URI.create(url)));
			}
			phase(job, "EXTRACTING");
			log.info("Protocol import {} loading substance data from catalog {}", job.getId(), request.catalogVersionId());
			var substances = catalog.read(request.catalogVersionId(), request.catalogDate());
			log.info("Protocol import {} starting PDF extraction", job.getId());
			var result = extractor.process(new ProtocolExtractionRequest.Pdf(index, URI.create(request.indexUrl())),
					details, substances, request.catalogDate());
			phase(job, "SAVING");
			log.info("Protocol import {} saving extracted mappings", job.getId());
			data.replace(result, request, job.getId());
			log.info("Protocol import {} completed", job.getId());
		} catch (Exception ex) {
			log.error("Protocol import {} failed", job.getId(), ex);
			fail(job, ex instanceof IllegalArgumentException || ex instanceof CatalogUrlImporter.DownloadException
					? ex.getMessage() : "Unable to process or save protocols. See server logs for details.");
		} finally {
			for (Path path : staged) delete(path);
			if (directory != null) delete(directory);
			busy.set(false);
		}
	}

	private void phase(ProtocolImportEntity job, String phase) {
		job.setPhase(phase);
		jobs.save(job);
	}

	private void fail(ProtocolImportEntity job, String error) {
		job.setStatus(Status.FAILED);
		if (error == null || error.isBlank()) error = "Protocol import failed. See server logs for details.";
		job.setError(error.length() > 1000 ? error.substring(0, 1000) : error);
		jobs.save(job);
	}

	private void delete(Path path) {
		try {
			Files.deleteIfExists(path);
		} catch (IOException ex) {
			log.error("Unable to delete staged protocol input {}", path, ex);
		}
	}

	private ProtocolImportDto toDto(ProtocolImportEntity job) {
		return new ProtocolImportDto(job.getId(), job.getStatus(), job.getPhase(), job.getError(),
				job.getProtocolCount(), job.getMappingCount(), job.getCandidateCount(), job.getIssueCount());
	}
}
