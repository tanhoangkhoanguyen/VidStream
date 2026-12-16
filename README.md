# VidStream

[![CI](https://github.com/tanhoangkhoanguyen/VidStream/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/tanhoangkhoanguyen/VidStream/actions/workflows/ci.yml)
[![Smoke](https://github.com/tanhoangkhoanguyen/VidStream/actions/workflows/smoke.yml/badge.svg?branch=main)](https://github.com/tanhoangkhoanguyen/VidStream/actions/workflows/smoke.yml)

VidStream turns long research videos stored in [Box](https://www.box.com) into labeled, versioned datasets for machine learning. Workers on any machine cut the videos into short clips, a team labels them in the browser, and the labels are exported for training.

**Java 25 · Spring Boot · PostgreSQL · gRPC · Kubernetes (k3s) · Terraform · ffmpeg · Label Studio**

## Highlights

- **Scales out:** 3 worker VMs process video 2.85× as fast as 1, at about 41× real time ([benchmarks](#benchmarks)).
- **Survives crashes:** a worker can die at any point; another redoes its work, with no lost or duplicate clips.
- **One sign-in:** people use their Box account, and Box folder permissions decide who sees which dataset.
- **Runs only what is used:** a custom Kubernetes operator gives each dataset its own Label Studio and stops it when idle.
- **Used on real data:** deployed on Google Cloud, it cut 28 hours of video into about 8,600 clips.

## How it works

```mermaid
flowchart LR
  browser(["Browser"])
  box[("Box<br/>source videos")]

  subgraph host["Web host (k3s)"]
    traefik["Traefik<br/>TLS, access gate"]
    web["Web app<br/>Spring Boot"]
    operator["Dataset operator"]
    ls["Label Studio<br/>one per dataset"]
    db[("PostgreSQL<br/>catalog, job queue")]
    s3[("Garage (S3)<br/>clips")]
  end

  subgraph machines["Any machine"]
    worker["Workers<br/>ffmpeg"]
  end

  browser --> traefik
  traefik --> web
  traefik --> ls
  web --> db
  web -->|sign-in, folders| box
  operator -->|starts, stops| ls
  ls --> s3
  ls -->|webhooks| web
  worker -->|jobs over gRPC| web
  worker -->|reads video| box
  worker -->|uploads clips| s3
```

1. **Create:** a user signs in with Box and picks a folder. That folder becomes a dataset.
2. **Clip:** workers take jobs from the queue, read only the part of the video they need straight from Box, and upload clips of about 12 seconds.
3. **Label:** each clip becomes a task in the dataset's Label Studio.
4. **Export:** a version freezes the labels as JSON Lines with a checksum. The same labels always give the same file.

## Engineering decisions

| Problem | Solution |
|---|---|
| Many workers, one queue | Jobs are rows in PostgreSQL, claimed with `FOR UPDATE SKIP LOCKED` and shared fairly between datasets. No message broker to run. |
| A worker dies or stalls | Each job has a lease. A fencing token stops a worker that lost its lease from committing. |
| Cloud VMs reclaimed at any time | On shutdown a worker hands its jobs back at once, without using up an attempt. |
| Workers on untrusted networks | A worker holds only the server's address and a token: no database, storage or Box credentials. Files move over short-lived signed URLs. |
| Label Studio has no per-project access control | One instance per dataset, behind a gate that checks every request. |
| Label Studio sends each webhook only once | Events go to an inbox table first; a job every 10 minutes recovers the lost ones. |
| Storage fills up faster than people label | Quotas pause clipping, and fully labeled videos free their clips. |
| Sensitive data | Box is only ever read. Its tokens are encrypted with AES-256-GCM; file names, tokens and signed URLs stay out of logs and the database. |

More in [failure modes](docs/failure-modes.md) and [known limitations](docs/limitations.md).

## Benchmarks

The same 4 hours of video on Google Cloud Spot VMs (`t2d-standard-8`, 8 vCPUs each):

| Worker VMs | Time | Speedup | Speed |
|---|---|---|---|
| 1 | 16 min 43 s | 1.00× | 14× real time |
| 2 | 8 min 34 s | 1.95× | 28× real time |
| 3 | 5 min 52 s | 2.85× | 41× real time |

The web host stayed under 25% CPU on average, so it was not the bottleneck. In a separate test, 100 concurrent claimers took 5,000 jobs from the queue with no duplicates. Setup and details: [docs/benchmarks.md](docs/benchmarks.md).

## Tech stack

| Area | Tools |
|---|---|
| Backend | Java 25 (virtual threads), Spring Boot 4.1, Spring Security (OAuth 2.0), gRPC, Thymeleaf |
| Data | PostgreSQL 17, Flyway, Garage (S3-compatible storage) |
| Media and labeling | ffmpeg, Label Studio |
| Platform | Docker, k3s, Kustomize, Traefik, cert-manager, Java Operator SDK |
| Infrastructure | Terraform for Google Cloud and Oracle Cloud, cloud-init |
| CI/CD | GitHub Actions: tests, amd64 and arm64 images, Trivy and gitleaks scans, deploy by image digest |
| Testing | JUnit, Testcontainers, WireMock, ArchUnit |

## Run it locally

You need Docker, [k3d](https://k3d.io), kubectl, [mkcert](https://github.com/FiloSottile/mkcert) (run `mkcert -install` once), OpenSSL and JDK 25. On Windows, use Git Bash.

This starts the whole system on your machine with a fake Box, so no account is needed, then runs one video through it:

```sh
deploy/overlays/k3d/up.sh smoke
./gradlew :server:smokeTest
```

To use your own Box account instead, follow [deploy/overlays/k3d](deploy/overlays/k3d/README.md). To remove everything: `k3d cluster delete vidstream`.

### Tests

```sh
./gradlew check   # needs Docker and ffmpeg
```

More than 250 tests. Integration tests run against real PostgreSQL, Garage and k3s containers, and the build fails below 80% line or 60% branch coverage.

## Repository

| Path | Contents |
|---|---|
| [server/](server/) | The application. One image runs as web app, worker or operator. |
| [deploy/](deploy/) | Kubernetes manifests: local, test and production |
| [infra/](infra/) | Terraform and first-boot setup |
| [docs/](docs/) | User guide, operations, benchmarks and design research |

**Docs:** [set up a dataset](docs/user-guide/dataset-setup.md) · [label](docs/user-guide/labeling.md) · [export versions](docs/user-guide/versions.md) · [operations](docs/ops.md) · [design research](docs/spikes/)

## Status

Version 1 is complete. The cloud deployment was shut down after the benchmarks in December 2026, so there is no live demo; the steps above run the full system locally.
