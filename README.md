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

현재 작업 트리의 `Reservation`은 `user_id`, `movie_id`를 `Long` 값으로 저장합니다. 예약 테이블에는 이 두 컬럼의 외래 키 제약과 보조 인덱스가 없습니다. 예약 생성·수정 API는 서비스에서 사용자와 영화가 존재하는지 조회합니다. 영화와 카테고리의 `ManyToOne` 관계는 유지됩니다.

```text
reservation.user_id  → user.id   (애플리케이션에서 존재 여부 확인)
reservation.movie_id → movie.id  (애플리케이션에서 존재 여부 확인)
movie.category_id    → category.id (JPA ManyToOne)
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

예약의 `user_id`, `movie_id` 값을 바꾸고 `200 OK`와 수정된 예약 정보를 반환합니다.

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

현재 [ReservationRepository](src/main/java/org/example/test/dbreplicationtest/repository/ReservationRepository.java)의 `fullScan()`이 실행하는 네이티브 SQL입니다.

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

### 이번 측정 환경

2026-12-27 로컬 Docker `mysql1`의 MySQL 8.4.0, `mydb`에서 직접 확인했습니다. 행 수는 예약 100,000건, 사용자 100,000건, 영화 200,000건, 카테고리 100건입니다. `SHOW CREATE TABLE reservation`에는 `PRIMARY KEY (id)`만 있고 `user_id`, `movie_id` 외래 키 및 보조 인덱스가 없습니다. 이는 현재 작업 트리의 `Reservation`이 두 ID를 단순 `Long` 컬럼으로 매핑한 상태와 일치합니다.

아래 시간은 MySQL에 직접 SQL을 보낸 결과입니다. HTTP 요청, JPA 엔티티 조회, 직렬화 시간은 포함하지 않습니다. 과거에 관측한 약 30초 결과와 다른 시점의 측정이며, 당시 DB 상태가 동일했는지는 확인되지 않았습니다. 이번 조회는 완료된 단일 실행값입니다.

### `EXPLAIN` 원본

```text
id  select_type  table  type    possible_keys  key      key_len  ref                rows    filtered  Extra
1   SIMPLE       r      ALL     NULL           NULL     NULL     NULL               100163  100.00    Using where
1   SIMPLE       u      eq_ref  PRIMARY        PRIMARY  8        mydb.r.user_id     1       100.00    Using index
1   SIMPLE       r2     ALL     NULL           NULL     NULL     NULL               100163  100.00    Using where; Not exists; Using join buffer (hash join)
```

`rows=100163`은 옵티마이저의 추정치입니다. `r`과 `r2`에는 사용할 수 있는 보조 인덱스가 없어 `ALL`로 표시됩니다. `u`는 `r.user_id`로 사용자 PK를 한 행씩 찾는 `eq_ref`입니다.

### `EXPLAIN ANALYZE`와 분석

동일 SQL에 `SET SESSION max_execution_time=10000`을 적용한 실행은 10초 제한에 걸려 중단됐습니다. 아래 `actual` 값은 **중단 시점까지의 부분 결과**이며 완료된 쿼리의 실행시간이 아닙니다.

```text
-> Limit: 10 row(s) (cost=1e+9 rows=10) (actual time=10000..10000 rows=0 loops=1)
    -> Hash antijoin (no condition), extra conditions: (r2.id <> r.id) and ((r2.user_id = r.user_id) or (r2.movie_id = r.movie_id)) (cost=1e+9 rows=10e+9) (actual time=10000..10000 rows=0 loops=1)
        -> Nested loop inner join (cost=45146 rows=100163) (actual time=0.121..124 rows=22162 loops=1)
            -> Filter: (r.user_id is not null) (cost=10089 rows=100163) (actual time=0.0949..6.37 rows=22162 loops=1)
                -> Table scan on r (cost=10089 rows=100163) (actual time=0.0931..5.05 rows=22162 loops=1)
            -> Single-row covering index lookup on u using PRIMARY (id=r.user_id) (cost=0.25 rows=1) (actual time=0.00514..0.00516 rows=1 loops=22162)
        -> Hash
            -> Table scan on r2 (cost=11000 rows=100163) (actual time=0.0183..2.77 rows=9551 loops=1)
```

`NOT EXISTS`는 다른 예약에서 같은 사용자 또는 같은 영화를 찾는 안티 조인입니다. `r2.user_id = r.user_id OR r2.movie_id = r.movie_id`는 해시 조인에 쓸 단일 동등 조인 키가 되지 않아 실행계획에 `Hash antijoin (no condition)`과 추가 필터로 나타납니다. 예약의 두 비교 컬럼에 인덱스가 없으므로 내부 예약을 효율적으로 찾아갈 경로도 없습니다.

10초 중단 시점에 최상단 `Limit`은 0행을 반환했습니다. `LIMIT 10`은 조건을 통과한 10행이 실제로 만들어져야 종료되므로 이 계획에서는 빠른 응답을 보장하지 않습니다. 동일 SQL은 120초 제한을 둔 첫 실행에서 중단됐고, 300초 제한으로 다시 실행했을 때 10행을 반환하며 **252.397초**에 완료됐습니다. 이 수치는 단일 실행값이며 이전 약 30초 관측과 차이가 나는 원인은 이번 측정만으로 확정할 수 없습니다.

## 실행 시간 측정

| 작업 | 이번 측정 결과 | 조건 |
| --- | ---: | --- |
| 예약 SELECT (`NOT EXISTS`, 최대 10행) | **252.397초** | 원본 SQL, 완료된 1회 실행 |
| 예약 INSERT (단건) | **0.117 ms** | 1회 워밍업 후 20회 중앙값 |
| 예약 UPDATE (`user_id`, `movie_id` 변경) | **0.104 ms** | 1회 워밍업 후 20회 중앙값 |
| 예약 DELETE (단건) | **0.077 ms** | 1회 워밍업 후 20회 중앙값 |

쓰기 측정은 같은 MySQL 세션에서 아래 SQL 형태를 각 회차마다 순서대로 실행했습니다. 존재하는 사용자·영화 ID와 사용되지 않는 예약 ID를 사용했으며, 매 회차 `ROLLBACK`해서 예약 행을 남기지 않았습니다.

```sql
START TRANSACTION;
INSERT INTO reservation (id, user_id, movie_id) VALUES (?, ?, ?);
UPDATE reservation SET user_id = ?, movie_id = ? WHERE id = ?;
DELETE FROM reservation WHERE id = ?;
ROLLBACK;
```

각 SQL 직전과 직후의 `NOW(6)` 차이를 마이크로초로 구해 밀리초로 표시했습니다. 쓰기 시간은 단일 SQL 실행 구간만 포함합니다. 트랜잭션 `COMMIT`, HTTP 왕복, JPA의 사용자·영화 존재 확인과 ID 생성은 포함하지 않습니다. 이전 README의 단일 실행값은 이번 스키마·반복 측정과 조건이 달라 교체했습니다.
