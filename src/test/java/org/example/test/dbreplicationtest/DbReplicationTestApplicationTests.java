package org.example.test.dbreplicationtest;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "db.seed.enabled=false")
class DbReplicationTestApplicationTests {

    @Test
    void contextLoads() {
    }

}
