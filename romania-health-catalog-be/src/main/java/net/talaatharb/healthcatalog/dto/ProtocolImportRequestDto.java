package net.talaatharb.healthcatalog.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ProtocolImportRequestDto(@NotNull UUID catalogVersionId, @NotNull LocalDate catalogDate,
		@NotBlank @Size(max = 2048) String indexUrl,
		@NotEmpty @Size(max = 8) List<@NotBlank @Size(max = 2048) String> detailUrls) { }
