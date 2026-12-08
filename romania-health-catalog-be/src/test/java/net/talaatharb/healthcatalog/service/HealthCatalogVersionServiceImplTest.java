package net.talaatharb.healthcatalog.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import net.talaatharb.healthcatalog.model.DrugEntity;
import net.talaatharb.healthcatalog.model.HealthCatalogVersionEntity;
import net.talaatharb.healthcatalog.repository.DrugRepository;
import net.talaatharb.healthcatalog.repository.HealthCatalogVersionRepository;

@ExtendWith(MockitoExtension.class)
class HealthCatalogVersionServiceImplTest {
	
	@InjectMocks
	private HealthCatalogVersionServiceImpl healthCatalogVersionService;
	
	@Mock
	private HealthCatalogVersionRepository healthCatalogVersionRepository;

	@Mock
	private DrugRepository drugRepository;

	@Test
	void testSearchDrugs_UsesLatestVersionAndPreservesPageable() {
		var version = new HealthCatalogVersionEntity();
		version.setId(UUID.randomUUID());
		var pageable = PageRequest.of(0, 7, Sort.by("updateDate").descending());
		Page<DrugEntity> result = Page.empty(pageable);
		when(healthCatalogVersionRepository.findFirstByOrderByIssueDateDesc()).thenReturn(Optional.of(version));
		when(drugRepository.searchActiveDrugs(version.getId(), "%vero%", pageable)).thenReturn(result);

		assertSame(result, healthCatalogVersionService.searchDrugs("VeRo", pageable));
		verify(drugRepository).searchActiveDrugs(version.getId(), "%vero%", pageable);
	}

	@Test
	void testSearchDrugs_WithoutVersionsIsNotFound() {
		when(healthCatalogVersionRepository.findFirstByOrderByIssueDateDesc()).thenReturn(Optional.empty());

		var exception = assertThrows(ResponseStatusException.class,
				() -> healthCatalogVersionService.searchDrugs("vero", PageRequest.of(0, 7)));

		assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
		verifyNoInteractions(drugRepository);
	}

	@Test
	void testGetAllAvailableVersions() {
		healthCatalogVersionService.getAllAvailableVersions();
		
		verify(healthCatalogVersionRepository).findAllByOrderByIssueDateDesc();
	}

}
