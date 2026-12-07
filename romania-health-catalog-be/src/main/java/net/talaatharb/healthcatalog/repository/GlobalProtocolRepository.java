package net.talaatharb.healthcatalog.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import net.talaatharb.healthcatalog.model.GlobalProtocolEntity;

public interface GlobalProtocolRepository extends JpaRepository<GlobalProtocolEntity, String> {
	@Query("""
			select distinct p from GlobalProtocolMappingEntity m join m.protocol p
			where m.substanceKey = :key order by p.code
			""")
	List<GlobalProtocolEntity> findForSubstance(@Param("key") String key);
}
