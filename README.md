# DBReplicationTest

예약 데이터 10만 건을 중심으로 **인덱스 유무에 따른 실행계획과 SQL 실행 시간**, **쓰기 비용**, **MySQL 복제와 읽기·쓰기 분리**를 실험한 Spring Boot 프로젝트입니다. `main`은 전체 실험의 안내 문서이며, 실행 가능한 코드와 상세 기록은 `v1`, `v2`, `v3` 브랜치에 있습니다.

## 브랜치별 실험

| 브랜치 | 핵심 변경 | 확인한 내용 |
| --- | --- | --- |
| `v1` | 예약의 `user_id`, `movie_id`를 숫자 ID로 저장하고 예약 테이블에는 기본 키만 둠 | 보조 인덱스가 없는 조회의 `EXPLAIN`/`EXPLAIN ANALYZE`, 조회·쓰기 SQL 시간 |
| `v2` | 두 컬럼에 `idx_reservation_user_id`, `idx_reservation_movie_id` 추가 | 같은 SQL의 실행계획 변화, 조회 5회·쓰기 20회 반복 측정 |
| `v3` | v2의 인덱스를 유지하고 MySQL primary/replica 구성 추가 | GTID 기반 비동기 복제, 읽기 전용 트랜잭션의 replica 라우팅과 검증 |

`v1`과 `v2`는 단일 MySQL을 사용했습니다. `v3`는 별도 Docker 볼륨의 MySQL 두 대를 사용합니다. **v3 복제 구성의 새로운 성능 측정값은 없습니다.** 아래 성능 수치는 v1/v2의 단일 DB 실험 기록입니다.

```bash
git switch v1  # 인덱스 없는 예약 조회
git switch v2  # 예약 보조 인덱스
git switch v3  # primary/replica 복제
```

각 브랜치의 `README.md`에 그 시점의 실행 방법과 원본 실행계획이 있습니다. `main`에는 실험 코드를 합치지 않았으므로 애플리케이션은 해당 브랜치에서 실행합니다.

## 공통 실험 대상

- Java 17, Spring Boot 4.2.1, Spring Data JPA, MySQL 8.4.0(측정 당시)
- `Category`, `Movie`, `User`, `Reservation` 엔티티와 예약 생성·조회·수정·삭제 API
- 시드 목표: 카테고리 100건, 사용자 100,000건, 영화 200,000건, 예약 100,000건
- 예약 조회는 repository의 네이티브 SQL, 생성·수정·삭제는 서비스 트랜잭션 사용

시드는 기존 행을 지우지 않고 목표 수까지 1,000건씩 추가합니다. `db.seed.enabled=false`로 끌 수 있고 `db.seed.reservations`로 예약 목표를 조정할 수 있습니다. 여러 앱 인스턴스의 동시 시드를 막기 위해 MySQL named lock을 사용합니다.

예약의 `user_id`, `movie_id`는 엔티티 관계가 아닌 `Long` 값입니다. 예약 생성·수정 API는 사용자와 영화의 존재를 확인하지만 예약 테이블에는 이 두 컬럼의 외래 키 제약이 없습니다. 직접 SQL 쓰기는 API 검증을 거치지 않습니다. 영화의 `category_id` 관계는 유지됩니다. 기존 DB의 `ddl-auto=update`가 과거 외래 키나 인덱스를 제거한다고 가정하지 말고, 측정 전 `SHOW CREATE TABLE reservation`으로 실제 스키마를 확인해야 합니다.

### 공통 예약 조회 SQL

세 브랜치의 `ReservationRepository.fullScan()`은 같은 형태의 SQL을 사용합니다.

```sql
SELECT r.id, r.user_id, r.movie_id
FROM reservation AS r
JOIN `user` AS u ON u.id = r.user_id
WHERE NOT EXISTS (
    SELECT 1
    FROM reservation AS r2
    WHERE r2.id <> r.id
      AND (r2.user_id = r.user_id OR r2.movie_id = r.movie_id)
)
LIMIT 10;
```

다른 예약과 **같은 사용자 또는 같은 영화**를 공유하지 않는 예약을 최대 10건 찾습니다. `NOT EXISTS`는 일치하는 내부 행이 없는 바깥 행만 통과시키는 안티 조인입니다. `LIMIT 10`은 조건을 통과하는 10건을 찾기 전에는 종료할 수 없으므로 빠른 응답을 보장하지 않습니다. 메서드 이름 `fullScan`만으로 실제 접근 방식을 판단할 수는 없습니다.

## v1: 보조 인덱스가 없는 기준선

측정 당시 `reservation`에는 `PRIMARY KEY (id)`만 있었고 `user_id`, `movie_id`에는 보조 인덱스와 외래 키가 없었습니다.

| `EXPLAIN` 대상 | `type` | `key` | 의미 |
| --- | --- | --- | --- |
| 바깥 예약 `r` | `ALL` | 없음 | 예약 테이블 스캔 |
| 사용자 `u` | `eq_ref` | `PRIMARY` | 사용자 기본 키 단건 조회 |
| 내부 예약 `r2` | `ALL` | 없음 | 비교 컬럼의 인덱스가 없어 내부 예약도 스캔 |

`EXPLAIN ANALYZE`에서는 `Hash antijoin (no condition)`과 `r2.user_id = r.user_id OR r2.movie_id = r.movie_id` 추가 필터가 관측됐습니다. `OR`로 묶인 비교는 단일 해시 동등 조인 키가 되지 않았고, 내부 예약을 인덱스로 좁힐 수도 없었습니다. 10초 제한의 분석 실행은 결과 0행 상태에서 중단됐으므로 그 `actual` 값은 **완료 시간이 아닌 부분 결과**입니다. 일반 SELECT는 120초 제한 실행에서 중단된 뒤, 300초 제한으로 다시 실행했을 때 10행을 반환하며 **252.397초**에 완료됐습니다. 완료된 단일 실행값입니다.

## v2: 두 단일 컬럼 인덱스

`Reservation`의 `@Table(indexes = …)`로 아래 인덱스를 추가했습니다. 각 ID 조건의 접근 경로를 제공하며 INSERT와 인덱스 대상 열의 UPDATE·DELETE에는 인덱스 유지 작업이 생깁니다.

```sql
KEY idx_reservation_user_id (user_id)
KEY idx_reservation_movie_id (movie_id)
```

| `EXPLAIN` 대상 | `type` | `key` | 관측된 계획 |
| --- | --- | --- | --- |
| 바깥 예약 `r` | `ALL` | 없음 | 결과를 찾기 위해 스캔 |
| 사용자 `u` | `eq_ref` | `PRIMARY` | 기본 키 단건 조회 |
| 내부 예약 `r2` | `ALL` | 없음 | `Range checked for each record; Not exists` |

`r2`의 일반 `EXPLAIN`에 `ALL`과 `key=NULL`이 표시되지만, 각 반복에서 항상 전체 스캔했다는 뜻은 아닙니다. `Range checked for each record`는 바깥 행마다 접근 경로를 재평가한다는 뜻입니다. 실제 `EXPLAIN ANALYZE`에는 `Index range scan on r2 (re-planned for each iteration)`가 나타났습니다. 결과 10건을 찾을 때 바깥 예약 44행을 읽었고 내부 인덱스 범위 스캔은 반복당 평균 56,630행을 방문했습니다. **인덱스가 사용돼도 이 `OR` 조건의 상관 서브쿼리는 여전히 비용이 큽니다.** `EXPLAIN ANALYZE`의 전체 568ms는 계획 계측을 포함하므로 일반 SELECT 측정값과 구별합니다.

### 기록된 SQL 실행 시간

2026-12-27 로컬 Docker `mysql1`의 MySQL 8.4.0에서 예약 100,000건·사용자 100,000건·영화 200,000건·카테고리 100건을 기준으로 MySQL에 SQL을 직접 보내 측정했습니다.

| 작업 | v1: 보조 인덱스 없음 | v2: 보조 인덱스 2개 |
| --- | ---: | ---: |
| 예약 SELECT (`NOT EXISTS`, 최대 10행) | 252.397초, 완료된 1회 | **353.685ms**, 5회 중앙값 |
| 단건 INSERT | 0.117ms, 예열 후 20회 중앙값 | 0.177ms, 예열 후 20회 중앙값 |
| 단건 UPDATE (`user_id`, `movie_id`) | 0.104ms, 예열 후 20회 중앙값 | 0.191ms, 예열 후 20회 중앙값 |
| 단건 DELETE | 0.077ms, 예열 후 20회 중앙값 | 0.112ms, 예열 후 20회 중앙값 |

쓰기 측정은 각 반복에서 트랜잭션을 시작하고 SQL 문장 구간만 재서 `ROLLBACK`했습니다. `NOW(6)`의 마이크로초 차이를 사용했고, INSERT는 새 ID, UPDATE·DELETE는 기존 예약 한 건을 대상으로 했습니다. **커밋, HTTP 왕복, JPA 처리, ID 생성 및 API의 사용자·영화 존재 확인 시간은 포함되지 않습니다.** SELECT도 API 시간이 아닌 DB SQL 시간입니다.

v1 조회는 단일 실행이고 v2 조회는 반복 측정 중앙값이며 두 상태를 같은 시점에 통제해 번갈아 측정하지 않았습니다. 캐시·DB 상태 등의 차이를 분리하지 못했으므로 **인덱스만으로 조회가 몇 배 빨라졌다거나 쓰기가 몇 배 느려졌다고 확정할 수 없습니다.** 관측된 실행계획 차이와 각 상태의 SQL 실행 시간은 비교할 수 있습니다.

재확인할 때는 `SELECT VERSION()`, `SELECT COUNT(*) FROM reservation`, `SHOW CREATE TABLE reservation`으로 환경을 확인한 뒤 위 SQL의 앞에 `EXPLAIN`과 `EXPLAIN ANALYZE`를 각각 붙여 실행합니다. 일반 `EXPLAIN`의 `rows`는 추정치이며 `EXPLAIN ANALYZE`의 `actual rows`와 `loops`는 실행 정보입니다. 시간 제한으로 중단된 분석 결과를 완료 시간으로 기록해서는 안 됩니다.

## v3: GTID 복제와 읽기·쓰기 분리

`v3`의 `docker/compose.yaml`은 `mysql:8.4.0` primary와 replica를 별도 named volume으로 실행합니다. 호스트 포트는 primary `127.0.0.1:3307`, replica `127.0.0.1:3308`입니다. 두 서버는 고유한 `server_id`, row 기반 binary log, GTID를 사용합니다. replica에는 relay log와 읽기 전용 설정을 적용합니다.

```text
Spring Boot ── 쓰기·시드 ──> primary ── binlog/GTID ──> replica
            └─ 읽기 전용 트랜잭션 ────────────────────────> replica
                 host:3307                                host:3308
```

복제는 **비동기**이므로 primary의 변경이 replica에 적용되기 전에는 오래된 값이 보일 수 있습니다. `DataSourceConfig`는 두 Hikari 풀과 `LazyConnectionDataSourceProxy`를 만들고 읽기 전용 트랜잭션은 replica, 일반 쓰기 트랜잭션과 시드는 primary로 연결합니다. 이미 열린 쓰기 트랜잭션에 참여하는 조회는 같은 primary 연결을 사용합니다. replica 장애 시 자동 primary 대체나 장애 조치는 구현하지 않았습니다.

### v3 처음 실행

빈 Docker 볼륨에서 시작하는 절차입니다. 프로젝트 루트에서 실행합니다. 기존 단일 DB `mysql1`의 데이터는 새 볼륨으로 자동 이전되지 않습니다.

```bash
git switch v3
docker compose -f docker/compose.yaml up -d --wait
docker compose -f docker/compose.yaml exec -T primary mysql -uroot -proot -e \
  "CREATE USER IF NOT EXISTS 'replicator'@'%' IDENTIFIED BY 'replication123'; \
   GRANT REPLICATION SLAVE ON *.* TO 'replicator'@'%';"
docker compose -f docker/compose.yaml exec -T replica mysql -uroot -proot -e \
  "CHANGE REPLICATION SOURCE TO \
     SOURCE_HOST='primary', SOURCE_PORT=3306, \
     SOURCE_USER='replicator', SOURCE_PASSWORD='replication123', \
     SOURCE_AUTO_POSITION=1, GET_SOURCE_PUBLIC_KEY=1; \
   START REPLICA; \
   SET PERSIST super_read_only=ON;"
./gradlew bootRun
```

`CHANGE REPLICATION SOURCE TO`는 빈 replica에 **처음 한 번만** 실행합니다. 위 계정과 비밀번호는 로컬 실습용입니다. 앱의 기본 접속은 `root/root`이며 `DB_PRIMARY_URL`, `DB_PRIMARY_USERNAME`, `DB_PRIMARY_PASSWORD`, `DB_REPLICA_URL`, `DB_REPLICA_USERNAME`, `DB_REPLICA_PASSWORD`로 변경할 수 있습니다. 시드를 건너뛰려면 `./gradlew bootRun --args='--db.seed.enabled=false'`를 사용합니다.

### 복제와 라우팅 검증

```bash
docker compose -f docker/compose.yaml exec replica mysql -uroot -p -e 'SHOW REPLICA STATUS\G'
./gradlew test --tests '*ReplicaRoutingIntegrationTest'
```

복제 상태에서 `Replica_IO_Running: Yes`, `Replica_SQL_Running: Yes`, `Auto_Position: 1`, 오류 코드 0을 확인합니다. 특정 쓰기의 적용은 primary에서 확인한 GTID를 replica의 `WAIT_FOR_EXECUTED_GTID_SET('<GTID>', 10)`으로 기다린 뒤 조회할 수 있습니다. v3에 기록된 수동 검증에서는 primary의 테스트 행이 replica에 나타났고 replica 직접 INSERT는 `super_read_only`에 의해 거부됐습니다. 통합 테스트는 JPA가 일반 트랜잭션에서 `@@server_id=1`(primary), 읽기 전용 트랜잭션에서 `@@server_id=2`(replica)에 접속하는지 확인합니다. 테스트 실행에는 두 MySQL이 필요합니다.

`docker compose -f docker/compose.yaml down`은 볼륨을 유지합니다. `down -v`는 DB 데이터와 복제 상태를 삭제하므로 처음부터 다시 구성할 때만 사용합니다.

## API와 코드 위치

| 요청 | 기능 |
| --- | --- |
| `GET /api/reservations/full-scan` | 조회 결과를 최대 10개의 `[reservationId, userId, movieId]` 배열로 반환 |
| `POST /api/reservations` | `{"userId": 1, "movieId": 1}`로 예약 생성 |
| `PUT /api/reservations/{reservationId}` | 같은 본문 형식으로 예약 수정 |
| `DELETE /api/reservations/{reservationId}` | 예약 삭제 |

브랜치의 `src/main/java/org/example/test/dbreplicationtest/` 아래에 `controller`, `dto`, `entity`, `repository`, `seed`, `service`가 있고 v3에는 `config/DataSourceConfig.java`와 `docker/`가 추가됩니다. 실행계획의 원본 출력과 상세 측정 조건은 각 브랜치의 README를 참조하세요.
