# Smart E-Mobility Hub

A full-stack campus mobility simulator for shared electric vehicles, parking and charging reservations, and hub operations.

**Portfolio author** · Nguyễn Trần Tiểu Bảo · Backend & Database  
**Project** · Room 209 team project · CO3001 Software Engineering

## My contribution

I designed the administration workflows and worked on the Spring Boot administration backend for hubs, vehicles, charging points, and user accounts. I also worked on the PostgreSQL schema, Flyway migrations, and concurrency controls for allocating shared resources.

| Area | Where to look |
| --- | --- |
| Administration APIs | [Hubs](backend/src/main/java/com/room209/semh/api/controller/AdminHubController.java), [vehicles and charging infrastructure](backend/src/main/java/com/room209/semh/api/controller/AdminResourceController.java), [users](backend/src/main/java/com/room209/semh/api/controller/AdminUserController.java) |
| PostgreSQL schema and demo data | [Schema migration](backend/src/main/resources/db/migration/V1__init_schema.sql) and [seed migration](backend/src/main/resources/db/migration/V2__seed_demo_data.sql) |
| Concurrent allocation | [Allocation service](backend/src/main/java/com/room209/semh/service/ResourceAllocationService.java) and [concurrency tests](backend/src/test/java/com/room209/semh/integration/ResourceAllocationConcurrencyTest.java) |

PostgreSQL GiST exclusion constraints prevent overlapping active allocations for the same resource. Application transactions and row locks coordinate updates to shared state, with Flyway applying the schema and local demo data on startup.

## Administration demo

![Vehicles and charging infrastructure in the administration portal](docs/screenshots/admin-resources.png)

[Hub management](docs/screenshots/admin-hubs.png) · [User administration](docs/screenshots/admin-users.png)

## Run the demo

With Docker Desktop running, start the demo from the repository root.

```sh
docker compose up --build -d
```

The first build downloads base images and project dependencies.

Open [localhost:3000](http://127.0.0.1:3000/login) and sign in with a seeded role. Each account uses the local demo password `Demo@123`.

| Role | Email | Example workflow |
| --- | --- | --- |
| Admin | `admin.demo@school.example` | Review hubs, vehicles and charging points, and user accounts |
| Operator | `operator.demo@school.example` | Monitor hub operations and explore What-If simulation |
| Student | `student.demo@school.example` | Browse hubs, reserve an available vehicle, and view a trip |
| Private EV owner | `pev.demo@school.example` | Browse and reserve parking and charging resources |

The [health endpoint](http://127.0.0.1:18080/actuator/health) reports backend startup status. Compose binds the web and backend ports to the loopback interface for local use. To override ports or the simulation mode, copy [`.env.example`](.env.example) to `.env` and edit the values. Stop the demo with `docker compose down`.

<details>
<summary>Run with local Java, Node.js and PostgreSQL</summary>

Create an empty PostgreSQL 17 database named `semh_db` owned by `semh_user`. The backend defaults to `localhost:5432` and the local sample password `semh_pass_local`. Set `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` or `DB_PASSWORD` for a different local setup.

From `backend/` with JDK 25 in PowerShell:

```powershell
.\mvnw.cmd -DskipTests package
$env:SEMH_MODE = 'DEMO'
$env:SERVER_ADDRESS = '127.0.0.1'
java -jar target/smart-e-mobility-hub-0.0.1-SNAPSHOT.jar
```

In a second terminal, run these commands from `frontend/` with Node.js 22.18 or later:

```sh
npm ci
npm run dev
```

Open [localhost:5173](http://127.0.0.1:5173/login). Vite proxies API requests to the backend on port 8080.

</details>

## Architecture

```mermaid
flowchart LR
    Browser["Browser · React 19 + TypeScript"]
    Web["Nginx · static app + /api proxy"]
    API["Spring Boot · REST, sessions and CSRF"]
    DB[("PostgreSQL 17 · schema managed by Flyway")]
    Browser --> Web --> API --> DB
```

The Operations Control Center shows telemetry from a software simulator in demo mode. The student, private-owner, operator, and administration portals share the same API.

## Development checks

Run the frontend checks from `frontend/` with Node.js 22.18 or later.

```sh
npm ci
npm test
npm run build
```

Run the backend tests from `backend/` with JDK 25.

```powershell
.\mvnw.cmd test
```

On macOS or Linux, use `./mvnw test`.

## Credits

The original application was built by Room 209. Team members were Nguyễn Trần Tiểu Bảo, Nguyễn Thanh Bình, Nguyễn Đức Anh, Phạm Tuấn Duy, Nguyễn Hữu Duy, Ngô Gia Bảo, and Nguyễn Minh Cường.

This portfolio snapshot starts from team commit `5bb64ff` and packages the application, source tests, and an isolated local demo.
