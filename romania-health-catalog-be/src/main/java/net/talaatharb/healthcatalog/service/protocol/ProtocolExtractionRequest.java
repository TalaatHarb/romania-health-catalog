package net.talaatharb.healthcatalog.service.protocol;

import java.net.URI;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

/**
 * Files are staged by the caller. Source URLs are attribution, not download instructions.
 */
public record ProtocolExtractionRequest(Pdf index, List<Pdf> details, Path catalog, LocalDate catalogDate) {
	public record Pdf(Path file, URI url) { }
}
