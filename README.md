# DBReplicationTest

예약 테이블을 중심으로 MySQL 조회와 쓰기 성능을 확인하는 Spring Boot 프로젝트입니다. JPA로 카테고리, 영화, 사용자, 예약 데이터를 관리하고, 예약 조회는 네이티브 SQL을 사용합니다.

## 기술 구성

- Java 17
- Spring Boot 4.2.1, Spring MVC, Spring Data JPA
- MySQL 8.4 (`mysql:latest` 이미지)
- Hibernate 스키마 자동 업데이트 (`spring.jpa.hibernate.ddl-auto=update`)

## 프로젝트 구조

```text
src/main/java/org/example/test/dbreplicationtest/
├── controller/   HTTP API
├── dto/          예약 요청·응답과 조회 projection
├── entity/       Category, Movie, User, Reservation 엔티티
├── repository/   Spring Data JPA repository와 예약 네이티브 쿼리
├── seed/         시작 시 테스트 데이터 생성
└── service/      데이터 검증과 트랜잭션 처리
```

예약은 사용자와 영화에 각각 `ManyToOne`으로 연결됩니다. 영화는 카테고리에 `ManyToOne`으로 연결됩니다. 주요 테이블 관계는 다음과 같습니다.

```text
category 1 ── N movie 1 ── N reservation N ── 1 user
```

## 실행

프로젝트가 사용하는 MySQL 컨테이너는 아래 명령으로 실행합니다.

```bash
docker run -d --name mysql1 \
  -e MYSQL_ROOT_PASSWORD=root \
  -e MYSQL_DATABASE=mydb \
  -p 3306:3306 \
  mysql:latest
```

| 설정 | 값 |
| --- | --- |
| 컨테이너 | `mysql1` |
| 이미지 | `mysql:latest` |
| 데이터베이스 | `mydb` |
| 사용자 / 비밀번호 | `root` / `root` |
| 호스트 포트 | `3306` |

애플리케이션은 `localhost:3306/mydb`에 접속합니다. DB가 준비된 뒤 프로젝트 루트에서 실행합니다.

```bash
./gradlew bootRun
```

## API

### 전체 스캔 기준 조회

```http
GET /api/reservations/full-scan
```

요청 본문이나 query parameter는 없습니다. 응답은 최대 10개의 `[reservationId, userId, movieId]` 행 배열입니다. 현재 쿼리는 다른 예약과 `user_id` 또는 `movie_id`를 공유하는 예약을 `NOT EXISTS`로 제외합니다.

### 예약 생성

```http
POST /api/reservations
Content-Type: application/json

{
  "userId": 1,
  "movieId": 1
}
```

성공 시 `201 Created`와 `{ "reservationId": ..., "userId": 1, "movieId": 1 }`를 반환합니다.

### 예약 수정

```http
PUT /api/reservations/123
Content-Type: application/json

{
  "userId": 2,
  "movieId": 3
}
```

예약의 사용자와 영화 연결을 바꾸고 `200 OK`와 수정된 예약 정보를 반환합니다.

### 예약 삭제

```http
DELETE /api/reservations/123
```

성공 시 `204 No Content`를 반환합니다. 존재하지 않는 예약·사용자·영화 ID는 `404`, 양수가 아닌 사용자·영화 ID는 `400`입니다.

## 시드 데이터

시드는 `SeedData`가 애플리케이션 시작 시 실행하며, `db.seed.enabled`가 `false`가 아니면 활성화됩니다. 이미 있는 행을 지우지 않고 목표 개수에 도달할 때까지 추가하는 방식입니다. 테이블별 목표는 다음과 같습니다.

| 테이블 | 기본 목표 | 생성 방식 |
| --- | ---: | --- |
| `category` | 100 | 이름과 설명을 순번으로 생성 |
| `user` | 100,000 | 이름·나이·전화번호를 생성하고 `create_time`을 최근 365일 범위에 분산 |
| `movie` | 200,000 | 100개 카테고리에 순환 연결 |
| `reservation` | 100,000 | 사용자와 영화를 무작위로 연결 |

예약 목표는 `db.seed.reservations` 설정으로 바꿀 수 있습니다. 설정하지 않으면 100,000건입니다. 각 테이블은 1,000개 단위로 저장합니다. 여러 애플리케이션 인스턴스가 동시에 시드하지 않도록 MySQL named lock을 사용합니다.

예를 들어 예약 시드를 비활성화하려면 다음과 같이 실행합니다.

```bash
./gradlew bootRun --args='--db.seed.enabled=false'
```

## 쿼리와 실행계획

현재 예약 조회 네이티브 쿼리는 다음과 같습니다.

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

아래는 로컬 MySQL 8.4에서 예약 테이블의 `user_id`, `movie_id` 보조 인덱스를 실제로 제거한 뒤 확인한 `EXPLAIN` 결과입니다. 측정 당시 예약은 100,000건이었습니다. MySQL은 외래 키를 유지하는 데 필요한 자식 컬럼 인덱스를 요구하므로, 이 실험에서는 두 외래 키 제약도 함께 제거했습니다. 애플리케이션 코드에 `@Index`가 없는 것과 DB에 물리 인덱스가 없는 것은 같은 뜻이 아닙니다.

| 테이블 별칭 | 접근 방식 | 예상 행 | 인덱스 / 추가 정보 |
| --- | --- | ---: | --- |
| `r` | `ALL` | 100,163 | `possible_keys`, `key` 없음, `Using where` |
| `u` | `eq_ref` | 1 | `PRIMARY`, `Using index` |
| `r2` | `ALL` | 100,163 | `possible_keys`, `key` 없음, `Using where; Not exists; Using join buffer (hash join)` |

이 인덱스 제거 실행계획에는 `Range checked for each record`가 없습니다. `r2`는 전체 스캔 후 해시 조인 버퍼를 사용하는 계획입니다. 실제 `EXPLAIN ANALYZE`는 15초 제한에 도달해 완료되지 않았습니다. `LIMIT 10`이 있어도 anti-join 조건을 만족하는 결과를 찾기 위해 많은 행을 확인할 수 있습니다. 인덱스가 있는 별도 실행에서는 `Range checked for each record` 및 `r2`의 인덱스 범위 스캔이 확인됐으므로, 그 계획을 인덱스 없는 상태의 설명으로 혼용하면 안 됩니다.

인덱스 제거 상태의 원본 `EXPLAIN` 출력:

```text
id  select_type  table  type    possible_keys  key      key_len  ref                rows    filtered  Extra
1   SIMPLE       r      ALL     NULL           NULL     NULL     NULL               100163  100.00    Using where
1   SIMPLE       u      eq_ref  PRIMARY        PRIMARY  8        mydb.r.user_id     1       100.00    Using index
1   SIMPLE       r2     ALL     NULL           NULL     NULL     NULL               100163  100.00    Using where; Not exists; Using join buffer (hash join)
```

같은 상태에서 실행한 `EXPLAIN ANALYZE`는 아래처럼 15초에서 중단됐습니다. 출력은 중단 시점까지의 부분 결과이며, 쿼리의 완료 시간을 뜻하지 않습니다.

```text
-> Limit: 10 row(s) (actual time=15000..15000 rows=0 loops=1)
    -> Hash antijoin (no condition), extra conditions: (r2.id <> r.id) and ((r2.user_id = r.user_id) or (r2.movie_id = r.movie_id)) (actual time=15000..15000 rows=0 loops=1)
        -> Nested loop inner join (actual time=0.036..178 rows=33493 loops=1)
            -> Filter: (r.user_id is not null) (actual time=0.0262..8.7 rows=33493 loops=1)
                -> Table scan on r (actual time=0.0253..6.85 rows=33493 loops=1)
            -> Single-row covering index lookup on u using PRIMARY (id=r.user_id) (actual time=0.0049..0.00492 rows=1 loops=33493)
        -> Hash
            -> Table scan on r2 (actual time=0.0106..1.6 rows=9551 loops=1)
```

## 실행 시간 측정

아래 INSERT, UPDATE, DELETE 값은 2026-12-27 로컬 Docker MySQL 8.4에서 기록한 단일 실행 참고값입니다. 각 쓰기는 한 예약 행에 실행한 뒤 트랜잭션 전체를 `ROLLBACK`했습니다. INSERT에는 Hibernate가 확보한 ID를 직접 전달했습니다. 값은 HTTP 요청 왕복 시간이나 Hibernate ID 시퀀스 조회 시간을 포함하지 않습니다. 조회는 물리 인덱스 제거 상태에서 15초 제한으로 `EXPLAIN ANALYZE`를 실행했지만 완료되지 않아, 이전에 기록된 379.010ms를 이 인덱스 제거 실행계획의 조회 시간으로 제시하지 않습니다.

측정한 예약 쓰기 SQL 형태는 다음과 같습니다.

```sql
INSERT INTO reservation (id, user_id, movie_id) VALUES (?, ?, ?);

UPDATE reservation
SET user_id = ?, movie_id = ?
WHERE id = ?;

DELETE FROM reservation
WHERE id = ?;
```

| 작업 | 실행 시간 |
| --- | ---: |
| 예약 SELECT (`NOT EXISTS`, 최대 10행) | **15초 이상** — `EXPLAIN ANALYZE`의 15초 제한으로 중단, 완료 시간 미확인 |
| 예약 INSERT (단건) | 1.834 ms |
| 예약 UPDATE (PK로 단건 수정) | 0.220 ms |
| 예약 DELETE (PK로 단건 삭제) | 0.109 ms |

이 값은 한 번 측정한 참고값이며 캐시 상태, DB 부하, 데이터 개수와 분포에 따라 달라집니다. 비교 실험에서는 같은 DB 상태와 같은 쿼리로 여러 번 측정해 평균 또는 중앙값을 사용하는 것이 좋습니다.
