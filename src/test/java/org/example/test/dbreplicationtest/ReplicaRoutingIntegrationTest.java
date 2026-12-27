package org.example.test.dbreplicationtest;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest(properties = "db.seed.enabled=false")
class ReplicaRoutingIntegrationTest {
    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void jpaUsesPrimaryForWritesAndReplicaForReadOnlyTransactions() {
        TransactionTemplate write = new TransactionTemplate(transactionManager);
        int primaryId = write.execute(status -> serverId());

        TransactionTemplate read = new TransactionTemplate(transactionManager);
        read.setReadOnly(true);
        int replicaId = read.execute(status -> serverId());

        assertEquals(1, primaryId);
        assertEquals(2, replicaId);
    }

    private int serverId() {
        return ((Number) entityManager.createNativeQuery("SELECT @@server_id").getSingleResult()).intValue();
    }
}
