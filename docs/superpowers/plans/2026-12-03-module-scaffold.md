# Firebreak Module Scaffold Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Create the empty, buildable module structure for Firebreak: a Maven multi-module Spring Boot backend and an npm-workspaces React frontend.

**Architecture:** One Spring Boot app (`firebreak-app`) assembling 13 library modules, one per product area plus a shared `common`. Module boundaries are checked by a Spring Modulith test. Frontend is two Vite + React + TS apps (`web`, `status-page`) plus a `shared` TS package.

**Tech Stack:** Java 25, Spring Boot 4.2.0, Spring Modulith 2.2.0 (test), Maven 3.9.16 via wrapper 3.3.4, Node 24, npm workspaces, create-vite 9.4.0 (`react-ts` template), React Router 8.

**Spec:** `docs/superpowers/specs/2026-12-03-module-scaffold-design.md`

## Global Constraints

- All paths below are relative to `C:\Users\jay.chouksey_coditas\firebreak`.
- Maven `groupId` `com.firebreak`, version `0.1.0-SNAPSHOT`; artifactIds exactly as in the spec layout (`firebreak-<area>`).
- Java package root per module: `com.firebreak.<area>`; `api` sub-package is public, `internal` is private.
- Feature modules depend only on `firebreak-common`. Only `firebreak-app` depends on all modules.
- No datasource, JPA, JDBC or Flyway dependency anywhere.
- No feature code. No commits (spec: "Nothing committed unless asked"); every task ends with a verification step instead of a commit.

## Review Focus

1. Fresh Windows checkout with no Maven installed: `mvnw.cmd verify` must work → Task 1 verifies with the wrapper only; `.gitattributes` keeps `mvnw` LF and `mvnw.cmd` CRLF.
2. Wrong JDK on PATH (e.g. 21): build should fail with a clear message, not odd compile errors → Task 1 adds `maven-enforcer-plugin` `requireJavaVersion [25,)`.
3. A module importing another module's `internal` class → Task 2's `ModuleStructureTest` must fail; Task 2 Step 2 proves this with a temporary violation.
4. App started with no database available → Task 1 health test runs with no DB config and must be UP.
5. Status page served from a CDN path or custom domain → Task 3 sets `base: './'` in `apps/status-page/vite.config.ts` and checks built `index.html` uses relative asset paths.

---

### Task 1: Repo root, backend parent, `common` and `app`

**Files:**
- Create: `.gitignore`, `.gitattributes`
- Create: `backend/pom.xml`, `backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/maven-wrapper.properties`
- Create: `backend/firebreak-common/pom.xml`, `backend/firebreak-common/src/main/java/com/firebreak/common/package-info.java`, `.../common/DomainEvent.java`
- Create: `backend/firebreak-app/pom.xml`, `backend/firebreak-app/src/main/java/com/firebreak/FirebreakApplication.java`, `backend/firebreak-app/src/main/resources/application.yml`
- Test: `backend/firebreak-app/src/test/java/com/firebreak/HealthEndpointTest.java`

**Interfaces:**
- Produces: parent POM with `<modules>` list (Task 2 appends to it); `com.firebreak.common.DomainEvent` — `public interface DomainEvent { java.time.Instant occurredAt(); }`; `com.firebreak.FirebreakApplication` (`@SpringBootApplication`, `main`).

- [ ] **Step 1:** `git init` in `firebreak/`. `.gitignore` covers `target/`, `node_modules/`, `dist/`, `.idea/`, `*.iml`, `.vscode/`, `.env*`. `.gitattributes`: `* text=auto`, `mvnw text eol=lf`, `*.cmd text eol=crlf`.
- [ ] **Step 2:** Parent `backend/pom.xml`: parent `spring-boot-starter-parent:4.2.0`, `packaging pom`, `java.version` 25, imports `spring-modulith-bom:2.2.0` in `dependencyManagement`, declares all `firebreak-*` artifacts at `${project.version}` in `dependencyManagement`, `maven-enforcer-plugin` with `requireJavaVersion [25,)` and `banDuplicatePomDependencyVersions`. Modules list: `firebreak-common`, `firebreak-app`.
- [ ] **Step 3:** Generate the wrapper: download `apache-maven-3.9.16-bin.zip` from Maven Central into the scratchpad, then from `backend/` run `<scratch>/apache-maven-3.9.16/bin/mvn -N wrapper:wrapper -Dtype=only-script -Dmaven=3.9.16`. Expected: `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` created.
- [ ] **Step 4:** `firebreak-common` (jar, dep `spring-modulith-api` for annotations). `package-info.java` annotated `@org.springframework.modulith.ApplicationModule(type = ApplicationModule.Type.OPEN, displayName = "Common")`. Add `DomainEvent` as above.
- [ ] **Step 5: Write the failing test** `HealthEndpointTest` — `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `@AutoConfigureTestRestTemplate` (or `RestTestClient`, whichever Boot 4.2 provides); `GET /actuator/health` → status 200 and body contains `"status":"UP"`.
- [ ] **Step 6:** `firebreak-app` pom with deps `spring-boot-starter-web`, `spring-boot-starter-actuator`, `firebreak-common`; test deps `spring-boot-starter-test`, `spring-modulith-starter-test`; `spring-boot-maven-plugin`. Run `backend\mvnw.cmd -q verify` — Expected: FAIL (no `FirebreakApplication`).
- [ ] **Step 7:** Add `FirebreakApplication` and `application.yml` (`spring.application.name: firebreak`, `management.endpoints.web.exposure.include: health`).
- [ ] **Step 8:** Run `backend\mvnw.cmd verify` — Expected: `BUILD SUCCESS`, `HealthEndpointTest` passes.

### Task 2: The 12 feature modules and the boundary test

**Files:**
- Modify: `backend/pom.xml` (modules list), `backend/firebreak-app/pom.xml` (deps)
- Create for each area in `incident, people, catalog, context, comms, statuspage, actions, timeline, pir, reporting, admin, integrations`:
  - `backend/firebreak-<area>/pom.xml`
  - `backend/firebreak-<area>/src/main/java/com/firebreak/<area>/package-info.java`
  - `backend/firebreak-<area>/src/main/java/com/firebreak/<area>/api/package-info.java`
  - `backend/firebreak-<area>/src/main/java/com/firebreak/<area>/internal/package-info.java`
- Test: `backend/firebreak-app/src/test/java/com/firebreak/ModuleStructureTest.java`

**Interfaces:**
- Consumes: parent POM and `firebreak-common` from Task 1.
- Produces: 12 jars, each with an `api` named interface.

- [ ] **Step 1:** For each area: pom (jar, deps `firebreak-common`, `spring-modulith-api`); root `package-info.java` with `@ApplicationModule(displayName = "<Area>")` and a Javadoc line naming what it owns (copy the area description from the spec layout); `api/package-info.java` with `@NamedInterface("api")`; `internal/package-info.java` with Javadoc only ("Private to this module."). Add all 12 to parent `<modules>` and as deps of `firebreak-app`.
- [ ] **Step 2: Write the test** `ModuleStructureTest`:
  ```java
  @Test void modulesRespectBoundaries() { ApplicationModules.of(FirebreakApplication.class).verify(); }
  @Test void allAreasAreModules() {
      assertThat(ApplicationModules.of(FirebreakApplication.class).stream().map(ApplicationModule::getBasePackage).map(Object::toString))
          .contains("com.firebreak.incident", "com.firebreak.people", "com.firebreak.catalog", "com.firebreak.context",
                    "com.firebreak.comms", "com.firebreak.statuspage", "com.firebreak.actions", "com.firebreak.timeline",
                    "com.firebreak.pir", "com.firebreak.reporting", "com.firebreak.admin", "com.firebreak.integrations");
  }
  ```
  Prove the boundary check bites: temporarily add `com.firebreak.people.internal.Probe` and a class in `firebreak-incident` referencing it (with a temporary Maven dep on `firebreak-people`); run `mvnw.cmd verify` — Expected: `modulesRespectBoundaries` FAILS naming the violation. Remove both and the temporary dep.
  (`allAreasAreModules` needs a type in each module to be detected; if package-info alone isn't enough for detection, the fix is that `api/package-info.java` carries the annotation, which compiles to a class. If still undetected, add `api/<Area>Module.java` as an empty `final class` marker — and say so in the README.)
- [ ] **Step 3:** Run `backend\mvnw.cmd verify` — Expected: `BUILD SUCCESS`, 14 modules in the reactor summary, both tests pass.

### Task 3: Frontend workspaces

**Files:**
- Create: `frontend/package.json` (private, `workspaces: ["apps/*", "packages/*"]`, scripts `build`, `lint`, `dev:web`, `dev:status`)
- Create: `frontend/packages/shared/package.json` (`name: @firebreak/shared`, `exports` → `./src/index.ts`), `frontend/packages/shared/src/index.ts`, `frontend/packages/shared/tsconfig.json`
- Create via `npm create vite@9.4.0 <name> -- --template react-ts`: `frontend/apps/web`, `frontend/apps/status-page`; rename packages to `@firebreak/web`, `@firebreak/status-page`
- Create: `frontend/apps/web/src/features/<area>/index.ts` for each of the 12 areas, `frontend/apps/web/src/routes.tsx`
- Modify: `frontend/apps/web/src/App.tsx`, `frontend/apps/status-page/src/App.tsx`, `frontend/apps/status-page/vite.config.ts`

**Interfaces:**
- Produces: `@firebreak/shared` exports `type Severity = 'SEV1' | 'SEV2' | 'SEV3' | 'SEV4'` and `type IncidentState` (the 8 states from requirement §4 plus `'Declined'`) — the only shared types now, since both apps show incidents.

- [ ] **Step 1:** Scaffold both apps with create-vite, remove the template's demo content and assets, add `@firebreak/shared: "*"` as a dependency of both. Add `react-router` to `web`.
- [ ] **Step 2:** `web`: each `features/<area>/index.ts` exports a placeholder page component `<Area>Page` (heading with the area name). `routes.tsx` maps `/<area>` → `<Area>Page`; `App.tsx` renders a nav listing the 12 areas and the router outlet. `status-page`: `App.tsx` renders the heading "Status" only; `vite.config.ts` sets `base: './'`.
- [ ] **Step 3:** From `frontend/` run `npm install`, then `npm run build` and `npm run lint` — Expected: both succeed for both apps.
- [ ] **Step 4:** Check `frontend/apps/status-page/dist/index.html` asset URLs start with `./` — Expected: no `src="/assets` or `href="/assets`.

### Task 4: README and final check

**Files:**
- Create: `README.md`

- [ ] **Step 1:** `README.md`: one-paragraph intro linking `requirement.md`; table of backend modules → what each owns → requirement section (from the spec layout); frontend layout; module rules (api/internal, depend on `common` only, events for cross-area, `ModuleStructureTest` enforces); build and run commands (`backend\mvnw.cmd verify`, `backend\mvnw.cmd -pl firebreak-app spring-boot:run`, `npm install`, `npm run dev:web`, `npm run build`).
- [ ] **Step 2:** Run `backend\mvnw.cmd -pl firebreak-app -am spring-boot:run` in the background, `GET http://localhost:8080/actuator/health` — Expected: `{"status":"UP"}`. Stop it.
- [ ] **Step 3:** Run full `backend\mvnw.cmd verify` and `npm run build` once more — Expected: both green.
