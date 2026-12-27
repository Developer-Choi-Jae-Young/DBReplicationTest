# DBReplicationTest

예약 테이블의 조회와 쓰기 성능을 확인하는 Spring Boot 프로젝트입니다. 아래 설명과 수치는 **2026-12-27 현재 `v2` 작업 트리의 코드 및 로컬 `mysql1` 컨테이너**를 기준으로 확인했습니다. 엔티티 파일에 커밋되지 않은 변경이 있으므로 이전 `v2` 커밋만 체크아웃한 상태와는 다를 수 있습니다.

## 구성과 실행

- Java 17, Spring Boot 4.2.1, Spring Data JPA, MySQL 8.4.0(측정 당시)
- `spring.jpa.hibernate.ddl-auto=update`; DB 접속: `localhost:3306/mydb`, `root` / `root`
- 컨트롤러는 HTTP API, 서비스는 검증과 트랜잭션, 리포지토리는 JPA 및 조회용 네이티브 SQL을 담당합니다. `SeedData`는 시작 시 테스트 데이터를 채웁니다.

```text
src/main/java/org/example/test/dbreplicationtest/
├── controller/    예약 HTTP API
├── dto/           요청·응답 DTO
├── entity/        Category, Movie, User, Reservation
├── repository/    JPA 저장소와 fullScan 네이티브 SQL
├── seed/          시작 시 시드 데이터 생성
└── service/       예약 검증·트랜잭션·시드 저장
```

```bash
docker run -d --name mysql1 \
  -e MYSQL_ROOT_PASSWORD=root \
  -e MYSQL_DATABASE=mydb \
  -p 3306:3306 \
  mysql:latest
./gradlew bootRun
```

`mysql:latest`가 가리키는 MySQL 버전은 실행 시점에 따라 달라질 수 있습니다. 이 문서의 측정 DB는 `SELECT VERSION()` 결과 8.4.0입니다.

### 현재 예약 모델에서 주의할 점

`Reservation`은 `user_id`, `movie_id`를 `Long` 필드로 저장합니다. **`User`·`Movie`와 `@ManyToOne` 관계가 없고 DB에도 예약 테이블의 외래 키 제약이 없습니다.** API는 생성·수정 시 두 ID의 존재를 조회하지만, DB에 직접 쓰는 SQL은 이 검증을 거치지 않습니다. `Movie`의 `category_id`에는 `@ManyToOne` 관계가 있습니다.

예약 엔티티는 다음 두 보조 인덱스를 JPA `@Table(indexes = …)`로 선언합니다. 현재 DB의 `SHOW CREATE TABLE reservation`에서도 두 인덱스와 기본 키만 확인됐습니다.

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

예약 목표 개수는 `db.seed.reservations`로 변경할 수 있습니다. 이번 측정 시 DB에는 카테고리 100건, 사용자 100,000건, 영화 200,000건, 예약 100,000건이 있었습니다.

## 예약 조회 SQL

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
- 예전 약 30~32초(v1)와 약 400ms(v2) 조회값은 현재 조건에서 동시에 재측정한 비교가 아닙니다. 이번에 확인한 값은 **현재 인덱스가 있는 DB의 353.685ms 중앙값**입니다. 인덱스 추가만으로 몇 배 개선됐다고 이 측정에서 계산할 수 없습니다.
- 이전 문서의 INSERT·UPDATE·DELETE 단일 측정값은 외래 키 유무까지 다른 조건을 비교했습니다. 이번 표는 **현재 스키마 한 가지 조건**을 반복 측정한 결과이며, 인덱스 유무에 따른 쓰기 저하량은 보여주지 않습니다.
