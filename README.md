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

로컬 MySQL에서 확인한 `EXPLAIN` 결과입니다. 측정 당시 데이터 건수는 예약 100,000건, 사용자 100,000명, 영화 200,000건, 카테고리 100건이었습니다.

| 테이블 별칭 | 접근 방식 | 예상 행 | 인덱스 / 추가 정보 |
| --- | --- | ---: | --- |
| `u` | `index` | 99,118 | `PRIMARY`, `Using index` |
| `r` | `ref` | 1 | `user_id` 외래 키 인덱스 |
| `r2` | `ALL` | 208,541 | 인덱스 키 미선택, `Range checked for each record; Not exists` |

`r2`는 `NOT EXISTS` 상관 서브쿼리의 예약 테이블입니다. 조건의 `OR`가 `user_id`와 `movie_id`라는 서로 다른 인덱스 컬럼에 걸려 있어 MySQL은 이 서브쿼리에 단일 인덱스를 선택하지 못하고 `ALL` 스캔 계획을 세웁니다. `Range checked for each record`는 바깥 행마다 인덱스 범위를 검토한다는 뜻이며, 계획상 내부 테이블 스캔이 반복될 수 있습니다. `LIMIT 10`은 10개 결과가 확보되면 바깥 탐색을 멈출 수 있지만, 결과가 적거나 없으면 많은 행을 확인할 수 있습니다.

## 실행 시간 측정

아래 값은 2026-12-27 로컬 Docker MySQL 8.4에서 측정한 단일 실행의 SQL 서버 측 경과 시간입니다. SELECT는 현재 조회 쿼리를 실행해 최대 10행을 반환했습니다. INSERT, UPDATE, DELETE는 한 예약 행에 대해 각각 실행한 뒤 트랜잭션 전체를 `ROLLBACK`하여 테스트 데이터를 남기지 않았습니다. Insert에는 Hibernate가 확보한 ID를 직접 전달했습니다. 따라서 값은 HTTP 요청 왕복 시간이나 Hibernate ID 시퀀스 조회 시간을 포함하지 않습니다.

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
| 예약 SELECT (`NOT EXISTS`, 최대 10행) | 379.010 ms |
| 예약 INSERT (단건) | 1.834 ms |
| 예약 UPDATE (PK로 단건 수정) | 0.220 ms |
| 예약 DELETE (PK로 단건 삭제) | 0.109 ms |

이 값은 한 번 측정한 참고값이며 캐시 상태, DB 부하, 데이터 개수와 분포에 따라 달라집니다. 비교 실험에서는 같은 DB 상태와 같은 쿼리로 여러 번 측정해 평균 또는 중앙값을 사용하는 것이 좋습니다.
