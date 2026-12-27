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

예약 엔티티는 `user_id`, `movie_id` 각각에 JPA 인덱스를 선언합니다.

```java
@Table(indexes = {
    @Index(name = "idx_reservation_user_id", columnList = "user_id"),
    @Index(name = "idx_reservation_movie_id", columnList = "movie_id")
})
```

이 선언은 `user_id`, `movie_id` 인덱스를 JPA 엔티티에 명시합니다. 다만 v1에도 두 외래 키 관계가 있었고, MySQL InnoDB는 외래 키 지원 인덱스를 자동으로 생성할 수 있습니다. 따라서 이 선언만으로 v1에는 물리 인덱스가 없고 v2에서 처음 생겼다고 볼 수 없습니다. 현재 v2 DB의 `SHOW CREATE TABLE`에는 두 명시적 인덱스와 두 외래 키가 있습니다.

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

2026-12-27 로컬 MySQL 8.4의 예약 100,000건에서 확인한 v2 `EXPLAIN`은 다음과 같습니다. 당시 v1의 약 30초 측정과 데이터 상태·통계가 동일했는지는 확인되지 않았습니다.

| 별칭 | 접근 방식 | 예상 행 | 인덱스 / 추가 정보 |
| --- | --- | ---: | --- |
| `r` | `ALL` | 100,163 | `idx_reservation_user_id`가 후보지만 바깥 테이블은 전체 스캔 |
| `u` | `eq_ref` | 1 | `PRIMARY`, `Using index` |
| `r2` | `ALL` | 100,163 | 두 인덱스 후보, `Range checked for each record (index map: 0x6); Not exists` |

일반 `EXPLAIN`의 `key=NULL` 및 `type=ALL`만 보면 인덱스가 쓰이지 않는 것처럼 보입니다. 하지만 `Range checked for each record`는 바깥 행마다 인덱스 범위를 다시 검토한다는 뜻입니다. `EXPLAIN ANALYZE`에서 실제로 `Index range scan on r2 (re-planned for each iteration)`가 관측됐습니다. 따라서 이 실행계획에서는 `r`은 전체 스캔하지만, `r2`는 인덱스 범위 스캔을 반복 실행합니다.

인덱스가 있는 상태에서 얻은 원본 `EXPLAIN` 출력:

```text
id  select_type  table  type    possible_keys                                      key   key_len  ref                rows    filtered  Extra
1   SIMPLE       r      ALL     idx_reservation_user_id                            NULL  NULL     NULL               100163  100.00    Using where
1   SIMPLE       u      eq_ref  PRIMARY                                            PRIMARY 8      mydb.r.user_id     1       100.00    Using index
1   SIMPLE       r2     ALL     idx_reservation_user_id,idx_reservation_movie_id  NULL  NULL     NULL               100163  100.00    Range checked for each record (index map: 0x6); Not exists
```

인덱스가 있는 상태의 `EXPLAIN ANALYZE` 원본 출력:

```text
-> Limit: 10 row(s) (cost=1e+9 rows=10) (actual time=83.1..553 rows=10 loops=1)
    -> Nested loop antijoin (cost=1e+9 rows=10e+9) (actual time=83.1..553 rows=10 loops=1)
        -> Nested loop inner join (cost=45146 rows=100163) (actual time=0.133..0.514 rows=44 loops=1)
            -> Filter: (r.user_id is not null) (cost=10089 rows=100163) (actual time=0.0933..0.107 rows=44 loops=1)
                -> Table scan on r (cost=10089 rows=100163) (actual time=0.0905..0.0988 rows=44 loops=1)
            -> Single-row covering index lookup on u using PRIMARY (id=r.user_id) (cost=0.25 rows=1) (actual time=0.009..0.00903 rows=1 loops=44)
        -> Filter: ((r2.id <> r.id) and ((r2.user_id = r.user_id) or (r2.movie_id = r.movie_id))) (cost=11000 rows=100163) (actual time=12.6..12.6 rows=0.773 loops=44)
            -> Index range scan on r2 (re-planned for each iteration) (cost=11000 rows=100163) (actual time=0.0103..8.73 rows=56630 loops=44)
```

### `EXPLAIN ANALYZE` 상세 소견

v2 실행에서 바깥 `r`은 `ALL`로 표시되지만 `LIMIT 10`에 도달할 때까지 실제로 읽은 행은 44개입니다. `u`는 그 44행에 대해 PK 조회를 했고, 이 단계의 종료 시각은 약 0.514ms입니다. 대부분의 시간은 `r2`에서 소요됐습니다. `r2` 범위 스캔은 44회 실행되며 회당 평균 56,630행을 읽어 약 249만 행 방문에 해당합니다. 각 반복에서 `OR`와 `id <>` 조건을 확인한 뒤 `NOT EXISTS`를 통과한 10행을 찾자 종료했습니다. 따라서 `Range checked for each record`는 실제 인덱스 범위 스캔을 동반했지만, 이 쿼리 자체가 가벼운 인덱스 조회라는 뜻은 아닙니다.

과거 약 30초가 걸렸던 v1 DB의 `EXPLAIN ANALYZE` 원본은 확보되지 않았습니다. 현재 DB에서 `JOIN_ORDER(u,r)` 힌트로 당시 v1의 `u → r` 순서를 강제한 진단 실행은 다음과 같았습니다. 현재 DB는 v2 스키마이므로 과거 v1의 재측정 결과로 해석하지 않습니다.

```text
-> Limit: 10 row(s) (actual time=132..541 rows=10 loops=1)
    -> Nested loop antijoin (actual time=132..541 rows=10 loops=1)
        -> Nested loop inner join (actual time=0.239..0.419 rows=50 loops=1)
            -> Covering index scan on u using PRIMARY (actual time=0.0661..0.0757 rows=50 loops=1)
            -> Index lookup on r using idx_reservation_user_id (user_id=u.id) (actual time=0.006..0.00655 rows=1 loops=50)
        -> Filter: ((r2.id <> r.id) and ((r2.user_id = u.id) or (r2.movie_id = r.movie_id))) (actual time=10.8..10.8 rows=0.8 loops=50)
            -> Index range scan on r2 (re-planned for each iteration) (actual time=0.00939..7.62 rows=49633 loops=50)
```

이 진단 실행에서도 `r2` 범위 스캔이 50회 반복되고 회당 평균 49,633행을 읽었지만 약 541ms에 끝났습니다. 따라서 **조인 순서 차이만으로 v1의 약 30초와 v2의 약 400ms 차이를 설명할 수 없습니다.** 당시의 노드별 실행시간, 캐시, 데이터 배치와 통계가 남아 있지 않아서 실제 원인은 미확인입니다.

당시 기록된 v1 `EXPLAIN`은 `u(index) → r(ref) → r2(ALL)`이었고 `r2`에도 `Range checked for each record`가 있었습니다. v2의 위 `EXPLAIN`은 `r(ALL) → u(eq_ref) → r2(ALL)`입니다. 두 버전 모두 인덱스 범위 접근을 검토하는 계획이므로 `r2`의 `type=ALL`만으로 어느 버전도 무인덱스라고 판단할 수 없습니다.

외래 키만 선언한 임시 예약 테이블에 같은 100,000건을 복사한 별도 재현 실험에서는 MySQL이 두 외래 키 지원 인덱스를 자동 생성했고, `EXPLAIN ANALYZE`가 약 559ms였습니다. v2의 약 553ms와 한 번씩 비교한 값이라 유의미한 차이라고 볼 수 없습니다. 이전에 기록한 해시 조인과 15초 초과 결과는 외래 키와 보조 인덱스를 **모두 제거한 별도 조건**에서 나왔으며 v1 결과가 아닙니다.

## 실행 시간 측정

### 대용량 조회

당시 실제 v1 `fullScan`은 약 **30~32초**, v2 조회는 약 **400ms**로 관측됐습니다. 시간 차이는 실제 관측값이지만, 현재 증거만으로 명시적 JPA 인덱스 추가가 원인이라고 단정할 수 없습니다. v1의 외래 키 지원 인덱스가 이미 존재할 수 있고 당시 기록된 v1과 v2의 조인 순서도 다릅니다. 같은 데이터·DB 상태에서 두 버전의 `SHOW CREATE TABLE`, `EXPLAIN ANALYZE`, 반복 실행시간을 다시 비교해야 원인을 분리할 수 있습니다.

### 예약 쓰기

아래 값은 2026-12-27 로컬 Docker MySQL 8.4의 100,000건 DB에서 각 상태별 1회 측정입니다. 한쪽은 외래 키와 보조 인덱스를 모두 제거했고, 다른 쪽은 둘 다 유지했습니다. 즉 **v1 대 v2 쓰기 성능 비교가 아닙니다.** INSERT, UPDATE, DELETE는 각각 실행 후 트랜잭션을 `ROLLBACK`해 테스트 행을 남기지 않았습니다. INSERT에는 Hibernate 시퀀스의 다음 ID를 직접 전달했습니다. 시간은 HTTP 왕복이나 Hibernate ID 조회를 포함하지 않습니다.

쓰기 비교에 사용한 SQL 형태입니다. UPDATE는 비교 전후 같은 조건으로 `movie_id`를 PK 한 건에 변경했습니다.

```sql
INSERT INTO reservation (id, user_id, movie_id) VALUES (?, ?, ?);

UPDATE reservation SET movie_id = ? WHERE id = ?;

DELETE FROM reservation WHERE id = ?;
```

| 작업 | 외래 키·보조 인덱스 제거 | 외래 키·보조 인덱스 유지 | 관측된 차이 |
| --- | ---: | ---: | ---: |
| 예약 INSERT (단건) | 0.271 ms | 0.250 ms | -0.021 ms |
| 예약 UPDATE (PK로 `movie_id` 수정) | 0.134 ms | 0.276 ms | +0.142 ms |
| 예약 DELETE (PK로 단건 삭제) | 0.100 ms | 0.233 ms | +0.133 ms |

쓰기 시간은 모두 단일 실행값이라 INSERT는 오히려 인덱스가 있는 상태에서 약간 짧게 측정되는 등 노이즈가 큽니다. 이 결과로 v1과 v2의 쓰기 비용이나 인덱스만의 비용을 계산할 수 없습니다. 같은 외래 키 조건에서 반복 측정한 중앙값이 필요합니다.
