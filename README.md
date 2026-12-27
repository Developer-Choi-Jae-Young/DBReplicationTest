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

`v1`의 `Reservation`에는 명시적인 `@Index`는 없지만 `user_id`, `movie_id` 외래 키 관계가 있습니다. MySQL InnoDB는 외래 키 지원 인덱스를 자동 생성할 수 있으므로, `v1`을 물리 인덱스가 없는 버전으로 취급하면 안 됩니다. 아래는 v1 조회를 약 30초로 관측했을 당시 기록한 `EXPLAIN`입니다. 당시 예약은 100,000건이었으며 `rows`는 옵티마이저의 예상값입니다.

| 테이블 별칭 | 접근 방식 | 예상 행 | 인덱스 / 추가 정보 |
| --- | --- | ---: | --- |
| `u` | `index` | 99,118 | `PRIMARY`, `Using index` |
| `r` | `ref` | 1 | `user_id` 외래 키 지원 인덱스 |
| `r2` | `ALL` | 208,541 | `Range checked for each record; Not exists` |

이 계획은 `u → r → r2` 순서로 접근합니다. `r2`의 `type=ALL`, `key=NULL`만으로 인덱스가 전혀 없었다고 해석할 수 없습니다. `Range checked for each record`는 바깥 행마다 인덱스 범위 접근 가능성을 재검토한다는 뜻입니다. 다만 당시 `EXPLAIN ANALYZE` 결과는 남아 있지 않아 실제 범위 스캔 횟수나 30초의 정확한 원인을 이 계획만으로 확정할 수 없습니다.

나중에 같은 100,000건을 복사한 임시 테이블에 외래 키만 선언해 확인했을 때도 MySQL은 `user_id`, `movie_id` 인덱스를 자동 생성했습니다. 그 임시 테이블에서는 조인 순서가 `r → u → r2`로 달라졌고 `EXPLAIN ANALYZE`가 약 559ms였습니다. 이 결과는 당시 v1의 약 30초 실행을 재현하지 못했으며, 데이터 배치와 통계, 선택한 조인 순서에 따라 성능이 달라질 수 있음을 보여줍니다.

### `EXPLAIN ANALYZE` 재현 실험과 해석

과거 약 30초가 걸렸던 DB의 `EXPLAIN ANALYZE` 출력은 보관돼 있지 않습니다. 현재 DB에는 v2의 명시적 인덱스가 남아 있으므로, 아래는 **과거 v1의 실측 계획이 아닙니다.** 현재 예약 100,000건에서 `JOIN_ORDER(u,r)` 힌트로 당시 `u → r` 조인 순서만 강제한 진단 실험입니다. `EXPLAIN`에서 `u=index`, `r=ref`, `r2=ALL`과 `Range checked for each record`를 확인한 뒤 실행했습니다.

```sql
EXPLAIN ANALYZE
SELECT /*+ JOIN_ORDER(u,r) */ r.id, r.user_id, r.movie_id
FROM reservation AS r
JOIN `user` AS u ON u.id = r.user_id
WHERE NOT EXISTS (
    SELECT 1 FROM reservation AS r2
    WHERE r2.id <> r.id
      AND (r2.user_id = r.user_id OR r2.movie_id = r.movie_id)
)
LIMIT 10;
```

```text
-> Limit: 10 row(s) (actual time=132..541 rows=10 loops=1)
    -> Nested loop antijoin (actual time=132..541 rows=10 loops=1)
        -> Nested loop inner join (actual time=0.239..0.419 rows=50 loops=1)
            -> Covering index scan on u using PRIMARY (actual time=0.0661..0.0757 rows=50 loops=1)
            -> Index lookup on r using idx_reservation_user_id (user_id=u.id) (actual time=0.006..0.00655 rows=1 loops=50)
        -> Filter: ((r2.id <> r.id) and ((r2.user_id = u.id) or (r2.movie_id = r.movie_id))) (actual time=10.8..10.8 rows=0.8 loops=50)
            -> Index range scan on r2 (re-planned for each iteration) (actual time=0.00939..7.62 rows=49633 loops=50)
```

이 재현 계획에서는 `r2` 범위 스캔이 바깥 행마다 50회 반복됐고, 회당 평균 49,633행을 읽었습니다. `NOT EXISTS`의 `OR` 조건과 `r2.id <> r.id` 필터를 확인하는 작업이 조회 비용의 대부분입니다. `LIMIT 10`은 조건을 통과한 10행을 찾은 뒤에야 종료합니다. 현재 DB에서는 같은 조인 순서도 약 **541ms**였으므로, 조인 순서 하나만으로 과거 약 30초를 설명할 수 없습니다. 당시 데이터 분포, 통계, 캐시 및 실제 노드별 시간은 확보되지 않아 원인을 확정하지 않습니다.

## 실행 시간 측정

아래 INSERT, UPDATE, DELETE 값은 2026-12-27 로컬 Docker MySQL 8.4에서 기록한 단일 실행 참고값입니다. 각 쓰기는 한 예약 행에 실행한 뒤 트랜잭션 전체를 `ROLLBACK`했습니다. INSERT에는 Hibernate가 확보한 ID를 직접 전달했습니다. 값은 HTTP 요청 왕복 시간이나 Hibernate ID 시퀀스 조회 시간을 포함하지 않습니다. 조회 시간은 당시 v1 코드에서 관측한 약 30초이며, 559ms 임시 테이블 실험과 구분합니다.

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
| 예약 SELECT (`NOT EXISTS`, 최대 10행) | 약 **30초** — 당시 v1 코드의 관측값 |
| 예약 INSERT (단건) | 1.834 ms |
| 예약 UPDATE (PK로 단건 수정) | 0.220 ms |
| 예약 DELETE (PK로 단건 삭제) | 0.109 ms |

이 값은 한 번 측정한 참고값이며 캐시 상태, DB 부하, 데이터 개수와 분포에 따라 달라집니다. 비교 실험에서는 같은 DB 상태와 같은 쿼리로 여러 번 측정해 평균 또는 중앙값을 사용하는 것이 좋습니다.
