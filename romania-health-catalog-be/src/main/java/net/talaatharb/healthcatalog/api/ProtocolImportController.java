package net.talaatharb.healthcatalog.api;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.healthcatalog.config.UploadSecretVerifier;
import net.talaatharb.healthcatalog.constants.ApiConstants;
import net.talaatharb.healthcatalog.dto.ProtocolDatasetDto;
import net.talaatharb.healthcatalog.dto.ProtocolImportDto;
import net.talaatharb.healthcatalog.dto.ProtocolImportRequestDto;
import net.talaatharb.healthcatalog.service.protocol.ProtocolDataService;
import net.talaatharb.healthcatalog.service.protocol.ProtocolImportService;

@RestController
@RequestMapping(ApiConstants.API_V1)
@RequiredArgsConstructor
@Slf4j
public class ProtocolImportController {
	private final ProtocolImportService imports;
	private final ProtocolDataService data;
	private final UploadSecretVerifier secrets;

	@PostMapping(value = "/protocol-imports", consumes = MediaType.APPLICATION_JSON_VALUE)
	@ResponseStatus(HttpStatus.ACCEPTED)
	public ProtocolImportDto update(@Valid @RequestBody ProtocolImportRequestDto request,
			@RequestHeader(name = UploadSecretVerifier.UPLOAD_SECRET, required = false) String secret) {
		secrets.verify(secret);
		return imports.start(request);
	}

	@GetMapping("/protocol-imports/{id}")
	public ProtocolImportDto status(@PathVariable UUID id,
			@RequestHeader(name = UploadSecretVerifier.UPLOAD_SECRET, required = false) String secret) {
		secrets.verify(secret);
		return imports.getStatus(id);
	}

	@GetMapping("/protocol-imports/{id}/result")
	public ResponseEntity<String> result(@PathVariable UUID id,
			@RequestHeader(name = UploadSecretVerifier.UPLOAD_SECRET, required = false) String secret) {
		secrets.verify(secret);
		return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
				.header("Content-Disposition", "attachment; filename=\"protocol-" + id + ".json\"")
				.body(imports.getResult(id));
	}

	@GetMapping("/protocols/sources")
	public ProtocolDatasetDto sources() {
		return data.metadata();
	}

	@ExceptionHandler(ResponseStatusException.class)
	public ProblemDetail handleRequestError(ResponseStatusException ex) {
		log.warn("Protocol import request rejected: {}", ex.getReason());
		return ex.getBody();
	}

	@ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
	public ProblemDetail handleInvalidBody() {
		log.warn("Invalid protocol import request body");
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
				"Supply a catalog version UUID, effective date (YYYY-MM-DD), index URL and one to eight detailed PDF URLs.");
	}
}
