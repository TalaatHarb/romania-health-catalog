package net.talaatharb.healthcatalog.service.protocol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.web.server.ResponseStatusException;

import net.talaatharb.healthcatalog.dto.ProtocolImportRequestDto;
import net.talaatharb.healthcatalog.model.CatalogImportEntity.Status;
import net.talaatharb.healthcatalog.model.ProtocolImportEntity;
import net.talaatharb.healthcatalog.repository.HealthCatalogVersionRepository;
import net.talaatharb.healthcatalog.repository.ProtocolImportRepository;
import net.talaatharb.healthcatalog.service.CatalogUrlImporter;

class ProtocolImportServiceTest {
	private final ProtocolImportRepository jobs = mock(ProtocolImportRepository.class);
	private final HealthCatalogVersionRepository versions = mock(HealthCatalogVersionRepository.class);
	private final ProtocolDataService data = mock(ProtocolDataService.class);
	private final TaskExecutor executor = mock(TaskExecutor.class);
	private final ProtocolImportService service = new ProtocolImportService(jobs, versions,
			mock(CatalogUrlImporter.class), mock(ProtocolCatalogSource.class), mock(ProtocolExtractionService.class), data, executor);

	@Test
	void releasesWorkerReservationAndRecordsFailureWhenSchedulingIsRejected() {
		var request = new ProtocolImportRequestDto(UUID.randomUUID(), LocalDate.of(2026, 12, 1),
				"https://cnas.ro/index.pdf", List.of("https://cnas.ro/details.pdf"));
		when(versions.existsById(request.catalogVersionId())).thenReturn(true);
		when(jobs.save(any())).thenAnswer(call -> call.getArgument(0));
		doThrow(new RejectedExecutionException("Executor unavailable")).when(executor).execute(any());
		for (int attempt = 0; attempt < 2; attempt++) {
			var error = assertThrows(ResponseStatusException.class, () -> service.start(request));
			assertEquals(503, error.getStatusCode().value());
		}
		verify(executor, times(2)).execute(any());
		var saved = org.mockito.ArgumentCaptor.forClass(ProtocolImportEntity.class);
		verify(jobs, times(4)).save(saved.capture());
		assertTrue(saved.getAllValues().stream().allMatch(j -> j.getStatus() == Status.FAILED));
		verifyNoInteractions(data);
	}

	@Test
	void marksInterruptedJobsFailedWithoutReplacingTheCommittedDataset() {
		var job = new ProtocolImportEntity();
		job.setId(UUID.randomUUID()); job.setStatus(Status.RUNNING); job.setPhase("EXTRACTING");
		when(jobs.findByStatus(Status.RUNNING)).thenReturn(List.of(job));
		service.recoverInterruptedImports();
		assertEquals(Status.FAILED, job.getStatus());
		assertTrue(job.getError().contains("server restart"));
		verify(jobs).save(job);
		verifyNoInteractions(data, executor);
	}
}
