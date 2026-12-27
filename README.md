# DBReplicationTest

예약 테이블의 조회와 쓰기 성능을 확인하는 Spring Boot 프로젝트입니다. `v3`에서는 Docker Compose로 MySQL primary/replica 비동기 복제를 구성하고, 애플리케이션의 조회 트랜잭션을 replica로 분리합니다. 아래 성능 측정값은 **복제 구성을 적용하기 전 `v2`의 별도 `mysql1` DB**에서 얻은 기록이며, 새 primary/replica의 성능 측정값이 아닙니다.

## 프로젝트 구성

- Java 17, Spring Boot 4.2.1, Spring Data JPA, MySQL 8.4.0
- `spring.jpa.hibernate.ddl-auto=update`; 기본 DB 접속: primary `localhost:3307/mydb`, replica `localhost:3308/mydb`
- 컨트롤러는 HTTP API, 서비스는 검증과 트랜잭션, 리포지토리는 JPA 및 조회용 네이티브 SQL을 담당합니다. `SeedData`는 시작 시 테스트 데이터를 채웁니다.

```text
src/main/java/org/example/test/dbreplicationtest/
├── controller/    예약 HTTP API
├── config/        primary/replica DataSource 연결
├── dto/           요청·응답 DTO
├── entity/        Category, Movie, User, Reservation
├── repository/    JPA 저장소와 fullScan 네이티브 SQL
├── seed/          시작 시 시드 데이터 생성
└── service/       예약 검증·트랜잭션·시드 저장
docker/compose.yaml  primary/replica 서비스, 포트, 데이터·설정 볼륨
docker/mysql/        각 MySQL 인스턴스의 .cnf 설정
```

## v3 MySQL 복제 구성

```text
Spring Boot ── 쓰기·시드 ──> primary:3306 ── GTID/binlog ──> replica:3306
            └─ 읽기 전용 조회 ────────────────────────────────> replica:3306
                                host:3307                     host:3308
```

`docker/compose.yaml`은 `mysql:8.4.0` 두 개를 같은 Docker 네트워크에 띄웁니다. primary가 정상 상태가 된 뒤 replica를 시작합니다. 호스트 포트는 기존 단일 컨테이너 `mysql1`의 3306과 충돌하지 않도록 3307/3308로 정했습니다. 두 포트는 호스트의 `127.0.0.1`에만 바인딩합니다.

| 인스턴스 | Compose 서비스 / 컨테이너 | 호스트 접속 | 데이터 볼륨 | 설정 파일 마운트 |
| --- | --- | --- | --- | --- |
| primary | `primary` / `dbrep-mysql-primary` | `127.0.0.1:3307` | `primary-data:/var/lib/mysql` | `docker/mysql/primary.cnf` → `/etc/mysql/conf.d/replication.cnf` (읽기 전용) |
| replica | `replica` / `dbrep-mysql-replica` | `127.0.0.1:3308` | `replica-data:/var/lib/mysql` | `docker/mysql/replica.cnf` → `/etc/mysql/conf.d/replication.cnf` (읽기 전용) |

Compose 파일 기준 상대 경로 `./mysql/*.cnf`가 실제 `docker/mysql/*.cnf`를 가리킵니다. 설정 파일은 컨테이너에서 읽기 전용으로 사용하고, DB 파일은 서로 다른 Docker named volume에 보관합니다. 두 설정 모두 고유한 `server_id`, row 기반 binlog, GTID 및 7일 binlog 보존을 지정합니다. replica 설정에는 relay log와 `read_only=ON`이 있습니다. 아래 명령으로 복제 연결을 만든 뒤 `super_read_only=ON`을 영속 설정합니다.

### 처음 설치하기

Docker Desktop/Engine과 Docker Compose가 실행 중인 상태에서 **프로젝트 루트**에서 실행합니다. Compose 파일이 `docker/` 아래에 있으므로 모든 Compose 명령에 `-f docker/compose.yaml`을 붙입니다. 이 절차는 primary·replica의 **빈 데이터 볼륨으로 처음 시작할 때** 수행합니다.

```bash
docker compose -f docker/compose.yaml up -d --wait
docker compose -f docker/compose.yaml ps
```

두 컨테이너가 `healthy`가 되면 primary에 복제 전용 계정을 만들고 권한을 부여합니다. 현재 Compose와 앱 설정은 로컬 실습용 `root/root`를 사용합니다. 아래 `replication123`도 실습용 비밀번호이며, 계정 비밀번호를 바꾸면 다음 replica 연결 명령의 `SOURCE_PASSWORD`도 같은 값으로 바꿔야 합니다.

```bash
docker compose -f docker/compose.yaml exec -T primary mysql -uroot -proot -e \
  "CREATE USER IF NOT EXISTS 'replicator'@'%' IDENTIFIED BY 'replication123'; \
   GRANT REPLICATION SLAVE ON *.* TO 'replicator'@'%';"
```

이어서 **처음 한 번만** replica에서 source를 지정하고 복제를 시작합니다. `SOURCE_HOST='primary'`는 Docker 네트워크 내부의 Compose 서비스 이름이며, 포트도 컨테이너 내부 포트 `3306`입니다. `SOURCE_AUTO_POSITION=1`은 GTID 기반 위치 추적을 사용합니다. `GET_SOURCE_PUBLIC_KEY=1`은 이 로컬 네트워크에서 사용하는 MySQL 인증을 위한 설정입니다.

```bash
docker compose -f docker/compose.yaml exec -T replica mysql -uroot -proot -e \
  "CHANGE REPLICATION SOURCE TO \
     SOURCE_HOST='primary', SOURCE_PORT=3306, \
     SOURCE_USER='replicator', SOURCE_PASSWORD='replication123', \
     SOURCE_AUTO_POSITION=1, GET_SOURCE_PUBLIC_KEY=1; \
   START REPLICA; \
   SET PERSIST super_read_only=ON;"
```

이미 source가 지정된 볼륨에 `CHANGE REPLICATION SOURCE TO`를 다시 실행할 필요는 없습니다. 재시작 후 복제가 멈춰 있다면 상태와 오류를 확인한 다음 `START REPLICA`를 실행합니다. 빈 replica를 기존 `mysql1`의 10만 건 데이터에 연결하는 절차는 아닙니다. `mysql1`의 데이터는 새 볼륨에 자동 복사되지 않으며, 기존 데이터를 이전하려면 일관된 백업과 GTID를 이용한 별도 초기 적재가 필요합니다.

```bash
./gradlew bootRun
```

애플리케이션은 기본적으로 primary의 `localhost:3307/mydb`와 replica의 `localhost:3308/mydb`에 각각 연결하며 두 계정 모두 `root/root`입니다. 아래 환경 변수로 연결을 바꿀 수 있습니다.

| 연결 | JDBC URL | 사용자 | 비밀번호 |
| --- | --- | --- | --- |
| primary | `DB_PRIMARY_URL` | `DB_PRIMARY_USERNAME` | `DB_PRIMARY_PASSWORD` |
| replica | `DB_REPLICA_URL` | `DB_REPLICA_USERNAME` | `DB_REPLICA_PASSWORD` |

`SeedData`가 primary에 데이터를 넣으면 변경 사항이 replica로 전파됩니다. 시드를 건너뛰려면 `./gradlew bootRun --args='--db.seed.enabled=false'`로 실행합니다. 초기 시드는 카테고리 100건, 사용자 10만 건, 영화 20만 건, 예약 10만 건을 생성하므로 완료까지 시간이 걸릴 수 있습니다.

### 애플리케이션의 읽기·쓰기 분리

`DataSourceConfig`는 primary와 replica에 별도 Hikari 연결 풀을 만들고, `LazyConnectionDataSourceProxy`가 트랜잭션의 읽기 전용 속성에 따라 연결을 선택합니다. `@Transactional(readOnly = true)`인 `ReservationService.fullScan()`과 서비스의 독립 조회는 replica로 갑니다. 예약 생성·수정·삭제, 시드 배치, JPA 스키마 갱신은 primary로 갑니다. 시드 중 `withSeedLock()`이 연 쓰기 트랜잭션에 참여하는 조회는 동일한 primary 연결을 사용하므로 방금 저장한 데이터에 접근할 수 있습니다.

트랜잭션이 시작된 후에는 그 트랜잭션의 연결이 유지됩니다. 복제는 비동기이므로 쓰기 직후 별도 읽기 전용 트랜잭션의 조회에는 지연이 있을 수 있습니다. replica가 사용할 수 없으면 읽기 전용 조회는 실패하며 자동 primary 대체나 장애 조치는 구성하지 않았습니다. 읽기·쓰기 분리 방식은 [Spring의 LazyConnectionDataSourceProxy 문서](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/jdbc/datasource/LazyConnectionDataSourceProxy.html)를 따릅니다.

JPA가 실제로 다른 서버에 연결되는지는 다음 통합 테스트로 확인할 수 있습니다. 이 테스트는 두 Docker MySQL이 실행 중이어야 하며 시드는 생성하지 않습니다.

```bash
./gradlew test --tests '*ReplicaRoutingIntegrationTest'
```

테스트는 일반 트랜잭션의 `@@server_id=1`과 읽기 전용 트랜잭션의 `@@server_id=2`를 확인합니다.

### 상태 확인과 수동 접속

```bash
docker compose -f docker/compose.yaml ps
docker compose -f docker/compose.yaml exec replica mysql -uroot -p -e 'SHOW REPLICA STATUS\G'
docker compose -f docker/compose.yaml exec primary mysql -uroot -p mydb
docker compose -f docker/compose.yaml exec replica mysql -uroot -p mydb
```

`SHOW REPLICA STATUS`에서 `Source_Host: primary`, `Replica_IO_Running: Yes`, `Replica_SQL_Running: Yes`, `Auto_Position: 1`, `Last_IO_Errno: 0`, `Last_SQL_Errno: 0`을 확인합니다. `Seconds_Behind_Source`는 지연의 참고값이며, 특정 트랜잭션의 적용 확인에는 `WAIT_FOR_EXECUTED_GTID_SET`을 사용합니다.

직접 전파를 확인하려면 primary에서 아래 SQL을 실행하고 replica에서 같은 행을 조회합니다. 확인 후 primary에서 테이블을 삭제하면 삭제도 복제됩니다.

```sql
-- primary
CREATE TABLE mydb.replication_probe (id BIGINT PRIMARY KEY, note VARCHAR(40) NOT NULL);
INSERT INTO mydb.replication_probe VALUES (1, 'from-primary');
SELECT @@GLOBAL.gtid_executed;

-- replica: 위 GTID 값을 사용해 적용을 기다린 뒤 조회
SELECT WAIT_FOR_EXECUTED_GTID_SET('<primary에서 조회한 GTID>', 10);
SELECT * FROM mydb.replication_probe;

-- primary: 검증 후 정리
DROP TABLE mydb.replication_probe;
```

`WAIT_FOR_EXECUTED_GTID_SET` 결과 `0`은 지정한 GTID가 적용됐다는 뜻이고 `1`은 시간 초과입니다. 실제 구성 검증에서 primary의 테스트 행이 replica에 나타났고, replica 직접 INSERT는 `super-read-only` 오류로 거부됐으며, primary의 테이블 삭제도 replica에 반영됐습니다. 시드를 끄고 Spring Boot를 시작했을 때 primary의 JPA 테이블과 인덱스가 replica에도 생성됐고, replica를 재시작한 후에도 복제 스레드와 `super_read_only=ON`이 유지됐습니다.

```bash
docker compose -f docker/compose.yaml down         # 컨테이너와 네트워크만 종료; 데이터 볼륨 유지
docker compose -f docker/compose.yaml up -d --wait # 다시 기동
```

데이터를 처음부터 다시 만들어야 할 때만 `docker compose -f docker/compose.yaml down -v`로 두 DB의 named volume을 삭제한 후 설치 절차를 다시 수행합니다. 이 명령은 기존 데이터와 복제 상태를 영구 삭제합니다. `.cnf`를 바꾼 경우 컨테이너 재시작이 필요합니다.

설정의 근거: [MySQL 8.4 GTID 복제 절차](https://dev.mysql.com/doc/refman/8.4/en/replication-gtids-howto.html), [CHANGE REPLICATION SOURCE TO 옵션](https://dev.mysql.com/doc/refman/8.4/en/change-replication-source-to.html), [MySQL Docker 이미지의 설정 파일 마운트](https://hub.docker.com/_/mysql).

### 이전 단일 DB와의 관계

이전 버전의 단일 DB 실행 명령은 `docker run -d --name mysql1 -e MYSQL_ROOT_PASSWORD=root -e MYSQL_DATABASE=mydb -p 3306:3306 mysql:latest`였습니다. 아래 벤치마크는 이 컨테이너의 MySQL 8.4.0에서 측정했습니다. v3 Compose의 named volume과는 별개입니다.

### 현재 예약 모델에서 주의할 점

`Reservation`은 `user_id`, `movie_id`를 `Long` 필드로 저장합니다. **`User`·`Movie`와 `@ManyToOne` 관계가 없고 DB에도 예약 테이블의 외래 키 제약이 없습니다.** API는 생성·수정 시 두 ID의 존재를 조회하지만, DB에 직접 쓰는 SQL은 이 검증을 거치지 않습니다. `Movie`의 `category_id`에는 `@ManyToOne` 관계가 있습니다.

예약 엔티티는 다음 두 보조 인덱스를 JPA `@Table(indexes = …)`로 선언합니다. 이전 측정 DB `mysql1`의 `SHOW CREATE TABLE reservation`에서도 두 인덱스와 기본 키만 확인됐습니다.

```sql
KEY idx_reservation_user_id (user_id)
KEY idx_reservation_movie_id (movie_id)
```

`ddl-auto=update`는 기존 DB의 불필요한 제약을 자동으로 제거하는 마이그레이션 수단이 아닙니다. 다른 DB에서 실행한다면 실제 제약과 인덱스는 `SHOW CREATE TABLE reservation`으로 확인해야 합니다.

## API

| 작업 | 요청 | 결과 |
| --- | --- | --- |
| 조회 | `GET /api/reservations/full-scan` | 최대 10개의 `[reservationId, userId, movieId]` 배열 |
| 생성 | `POST /api/reservations` | `201 Created`, 예약 정보 |
| 수정 | `PUT /api/reservations/{reservationId}` | `200 OK`, 수정된 예약 정보 |
| 삭제 | `DELETE /api/reservations/{reservationId}` | `204 No Content` |

생성·수정 본문은 `{"userId": 1, "movieId": 1}` 형식입니다. 사용자·영화·예약 ID가 없으면 `404`, `userId` 또는 `movieId`가 양수가 아니면 `400`을 반환합니다. 아래 성능 측정은 **HTTP API 시간이 아니라 MySQL에서 직접 실행한 SQL 시간**입니다.

## 시드 데이터

`db.seed.enabled=false`로 비활성화할 수 있습니다. 기본적으로 시작 시 기존 행을 지우지 않고 다음 목표 개수까지 1,000건씩 추가합니다. 여러 인스턴스의 동시 시드를 막기 위해 MySQL named lock을 사용합니다.

| 테이블 | 목표 개수 | 내용 |
| --- | ---: | --- |
| `category` | 100 | 순번을 붙인 이름·설명 |
| `user` | 100,000 | 이름·나이·전화번호, 최근 365일에 분산된 `create_time` |
| `movie` | 200,000 | 카테고리를 순환 선택 |
| `reservation` | 100,000 | 기존 사용자·영화 ID를 무작위 선택 |

예약 목표 개수는 `db.seed.reservations`로 변경할 수 있습니다. 아래 v2 측정 당시 `mysql1` DB에는 카테고리 100건, 사용자 100,000건, 영화 200,000건, 예약 100,000건이 있었습니다. 새 v3 DB는 빈 볼륨에서 시작해 시드가 채워질 때까지 이 개수와 다릅니다.

## 예약 조회 SQL: v2 단일 DB 측정 기록

`ReservationRepository.fullScan()`의 SQL을 그대로 실행했습니다.

```sql
SELECT r.id, r.user_id, r.movie_id
FROM reservation AS r
JOIN `user` AS u ON u.id = r.user_id
WHERE NOT EXISTS (
    SELECT 1
    FROM reservation AS r2
    WHERE r2.id <> r.id
      AND (
          r2.user_id = r.user_id
          OR r2.movie_id = r.movie_id
      )
)
LIMIT 10;
```

같은 사용자 **또는** 같은 영화를 가진 다른 예약이 없는 행을 최대 10건 찾습니다. `LIMIT` 때문에 전체 10만 건을 매번 읽는다는 뜻은 아닙니다.

### `EXPLAIN` 원본

```text
id  select_type  table  partitions  type    possible_keys                                      key      key_len  ref             rows    filtered  Extra
1   SIMPLE       r      NULL        ALL     idx_reservation_user_id                            NULL     NULL     NULL            100163  100.00    Using where
1   SIMPLE       u      NULL        eq_ref  PRIMARY                                            PRIMARY  8        mydb.r.user_id  1       100.00    Using index
1   SIMPLE       r2     NULL        ALL     idx_reservation_user_id,idx_reservation_movie_id  NULL     NULL     NULL            100163  100.00    Range checked for each record (index map: 0x6); Not exists
```

`rows`는 실제로 읽은 행 수가 아니라 옵티마이저의 추정치입니다. `r`은 테이블 스캔이고, `u`는 기본 키로 단건 조회합니다. `r2`는 일반 `EXPLAIN`에 `ALL`과 `key=NULL`로 나오지만, `Range checked for each record` 때문에 바깥 행마다 접근 경로를 다시 정합니다. 실제 접근은 아래 `EXPLAIN ANALYZE`에서 확인해야 합니다.

### `EXPLAIN ANALYZE` 원본

```text
-> Limit: 10 row(s)  (cost=1e+9 rows=10) (actual time=84.3..568 rows=10 loops=1)
    -> Nested loop antijoin  (cost=1e+9 rows=10e+9) (actual time=84.3..568 rows=10 loops=1)
        -> Nested loop inner join  (cost=45146 rows=100163) (actual time=0.14..0.529 rows=44 loops=1)
            -> Filter: (r.user_id is not null)  (cost=10089 rows=100163) (actual time=0.0785..0.0944 rows=44 loops=1)
                -> Table scan on r  (cost=10089 rows=100163) (actual time=0.0765..0.0871 rows=44 loops=1)
            -> Single-row covering index lookup on u using PRIMARY (id=r.user_id)  (cost=0.25 rows=1) (actual time=0.0096..0.00964 rows=1 loops=44)
        -> Filter: ((r2.id <> r.id) and ((r2.user_id = r.user_id) or (r2.movie_id = r.movie_id)))  (cost=11000 rows=100163) (actual time=12.9..12.9 rows=0.773 loops=44)
            -> Index range scan on r2 (re-planned for each iteration)  (cost=11000 rows=100163) (actual time=0.00953..9.21 rows=56630 loops=44)
```

이 실행에서는 결과 10건을 찾기까지 바깥 `r` 44행을 읽었습니다. 각 행에 대해 `r2`의 인덱스 범위 스캔을 다시 계획·실행했고, 회당 평균 56,630행을 방문했습니다. 대략 249만 회의 내부 행 방문이므로 인덱스가 실제 사용돼도 상관 서브쿼리 비용은 큽니다. `EXPLAIN ANALYZE`의 전체 568ms는 실행계획 계측을 포함합니다. 일반 SELECT 시간과 같은 수치로 취급하지 않습니다.

## 실행 시간 재측정

측정일: **2026-12-27**. 로컬 Docker `mysql1`의 동일한 100,000건 예약 테이블에서 실행했습니다. `NOW(6)`과 `TIMESTAMPDIFF(MICROSECOND, …)`로 MySQL 세션 내 SQL 시간을 쟀습니다. 클라이언트 연결, HTTP, JPA 처리 시간은 제외합니다. 단일 로컬 환경의 측정값이므로 다른 환경의 성능을 보장하지 않습니다.

| 작업 | 반복 측정 | 실행 시간 |
| --- | --- | ---: |
| 조회 (`fullScan` 원문) | 5회 | 352.190, 352.366, 353.685, 354.018, 374.412ms; **중앙값 353.685ms** |
| INSERT | 예열 1회 후 20회 | **중앙값 0.177ms** (0.133~0.414ms) |
| UPDATE | 예열 1회 후 20회 | **중앙값 0.191ms** (0.133~0.278ms) |
| DELETE | 예열 1회 후 20회 | **중앙값 0.112ms** (0.085~0.688ms) |

쓰기 측정 SQL은 다음과 같습니다. INSERT는 기존에 없는 ID, UPDATE·DELETE는 측정 당시 존재하는 예약 ID를 사용했습니다. UPDATE는 두 인덱스 대상 열을 모두 바꿨습니다. 각 반복마다 `START TRANSACTION` 후 SQL 한 문장의 시간을 측정하고 `ROLLBACK`했습니다. 세 작업 모두 매번 영향받은 행이 1건이었습니다.

```sql
INSERT INTO reservation (id, user_id, movie_id)
VALUES (9000000000000, 1, 1);

UPDATE reservation
SET user_id = 1, movie_id = 1
WHERE id = 4203752;

DELETE FROM reservation WHERE id = 4203752;
```

측정 후 예약 건수는 100,000건으로 유지됐고, 수정·삭제 대상 행의 값도 원래대로였습니다. 쓰기 수치에는 트랜잭션 커밋, Hibernate ID 생성, 사용자·영화 조회, API 왕복이 포함되지 않습니다.

### 이전 문서에서 잘못되거나 비교할 수 없던 내용

- 이전 README는 예약을 `@ManyToOne`으로 연결하고 DB에 외래 키가 있다고 설명했지만, **현재 코드와 DB에는 해당 관계·제약이 없습니다**.
- 예전 약 30~32초(v1)와 약 400ms(v2) 조회값은 동일 조건에서 동시에 재측정한 비교가 아닙니다. 위 v2 기록은 **인덱스가 있는 단일 DB의 353.685ms 중앙값**입니다. 이 수치만으로 인덱스 추가의 개선 배수를 계산할 수 없습니다.
- 이전 문서의 INSERT·UPDATE·DELETE 단일 측정값은 외래 키 유무까지 다른 조건을 비교했습니다. 위 표는 **v2 단일 DB 스키마 한 가지 조건**을 반복 측정한 결과이며, 인덱스 유무에 따른 쓰기 저하량은 보여주지 않습니다.
