package com.jep.condors.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;

import org.springframework.stereotype.Service;

@Service
public class EntityIdsService {

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional
    public int generateNextId( String idType ) {
        entityManager.createNativeQuery(
            "UPDATE entity_ids SET count = LAST_INSERT_ID(count + 1) " +
            "WHERE type = '" + idType + "'")
            .executeUpdate(); // <- use executeUpdate for non-select statements

        Number result = (Number) entityManager.createNativeQuery("SELECT LAST_INSERT_ID()")
            .getSingleResult();

        return result.intValue();
    }
}

