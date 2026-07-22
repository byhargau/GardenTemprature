# GardenThermal — CI/CD & GitOps

Deployment to AWS (OpenShift / ROSA) using **per-component GitHub Actions**
pipelines for CI and **OpenShift GitOps (Argo CD)** for CD. Kubernetes manifests
are packaged as **Helm** charts; environments are plain value overlays.

```
 Developer push ─▶ GitHub Actions (per component)
                     │  build + test
                     │  docker build ─▶ push to Amazon ECR (immutable <env>-<sha> tag)
                     │  bump image tag in deploy/envs/<env>/<component>.yaml  (git commit)
                     ▼
                 Git (this repo, GitOps source of truth)
                     ▲                       │  Argo CD watches deploy/**
                     │                       ▼
                 promote by editing    OpenShift GitOps (Argo CD ApplicationSet)
                 prod overlay tag       renders Helm ─▶ syncs to the cluster
                                              │
                                              ▼
                                   garden-dev / garden-staging / garden-prod
```

## Components & their pipelines

| Component   | CI workflow                        | Image (ECR repo)     | Chart                    |
|-------------|------------------------------------|----------------------|--------------------------|
| backend     | `.github/workflows/backend.yml`    | `garden-backend`     | `charts/app`             |
| frontend    | `.github/workflows/frontend.yml`   | `garden-frontend`    | `charts/app`             |
| sensors     | `.github/workflows/sensors.yml`    | `garden-sensors`     | `charts/app`             |
| grafana     | `.github/workflows/grafana.yml`    | `garden-grafana`     | `charts/app`             |
| db (schema) | `.github/workflows/db-migrations.yml` | `garden-db-migrate` | `charts/timescaledb`    |
| firmware    | `.github/workflows/firmware.yml`   | — (GH Release)       | — (flashed to hardware)  |

Each workflow is **path-filtered**, so a change under `backend/**` only triggers
the backend pipeline. Shared image build/push/tag-bump logic lives in the
reusable `.github/workflows/_build-push.yml`.

## Repository layout

```
deploy/
  charts/
    app/            # generic Deployment/Service/Route/HPA chart (backend/frontend/sensors/grafana)
    timescaledb/    # StatefulSet + PVC + PreSync migration Job
  values/           # env-INDEPENDENT base values per component
  envs/
    dev/  staging/  prod/   # env overlays (image tag lives here; CI bumps dev)
  argocd/
    project.yaml            # AppProject
    applicationset.yaml     # components x envs -> one Argo Application each
    root.yaml               # bootstrap app-of-apps
```

## Database (Tier C)

Self-managed **TimescaleDB StatefulSet** on an EBS `gp3` PVC. The schema is the
`garden-db-migrate` image (idempotent SQL from `db/init/`) run as an Argo CD
**PreSync hook Job** before every sync, so migrations always precede the app
rollout.

## One-time setup

1. **ECR repos:** `garden-backend`, `garden-frontend`, `garden-sensors`,
   `garden-grafana`, `garden-db-migrate`.
2. **GitHub OIDC → AWS:** create an IAM role trusted by GitHub's OIDC provider
   with ECR push permissions. Set repo **secret** `AWS_ROLE_ARN` and repo
   **variables** `AWS_REGION`, `ECR_REGISTRY`
   (`<acct>.dkr.ecr.<region>.amazonaws.com`).
3. **Replace placeholders:** swap `000000000000.dkr.ecr.eu-central-1.amazonaws.com`
   and `your-org/tempraturews` / `*.example.com` in `deploy/` for real values.
4. **Secrets:** install External Secrets Operator and create AWS Secrets Manager
   secrets `garden/timescaledb` (`username`,`password`), `garden/grafana`
   (`admin-password`), `garden/alerts` (telegram/discord/email keys).
5. **Bootstrap Argo CD:** `oc apply -f deploy/argocd/root.yaml`.

## Promotion flow

- **dev:** merge to `main` → CI bumps `deploy/envs/dev/<component>.yaml` → Argo
  auto-syncs `garden-dev`.
- **staging:** edit the tag in `deploy/envs/staging/<component>.yaml` (or a
  promotion workflow) → Argo auto-syncs `garden-staging`.
- **prod:** edit `deploy/envs/prod/<component>.yaml` to a pinned release tag →
  Argo shows *OutOfSync* → approve a **manual sync** (prod `autoSync: false`).

## DevSecOps (security gates)

Security is enforced at every stage — shift-left in CI plus runtime hardening.

| Stage            | Control                          | Where                                   |
|------------------|----------------------------------|-----------------------------------------|
| Pre-merge        | Secret scanning (gitleaks)       | `security.yml`                          |
| Pre-merge        | SAST (CodeQL, security-extended) | `codeql.yml` (Java + JS)                |
| Pre-merge        | SCA / vuln (Trivy fs)            | `security.yml`                          |
| Pre-merge        | IaC/Helm/Dockerfile misconfig    | `security.yml` (Trivy config)           |
| Build            | Image vuln scan — **gates** on CRITICAL/HIGH | `_build-push.yml` (Trivy)   |
| Build            | SBOM (SPDX) generation           | `_build-push.yml` (Syft)                |
| Build            | Keyless image signature + SBOM attestation | `_build-push.yml` (Cosign)    |
| Dependencies     | Automated updates                | `.github/dependabot.yml`                |
| Runtime          | Non-root, drop ALL caps, no priv-esc, seccomp `RuntimeDefault` | `charts/app` securityContext |
| Runtime          | Least-privilege NetworkPolicies  | `charts/app` (backend locked to fe/sensors) |
| Runtime          | Secrets never in Git             | External Secrets ← AWS Secrets Manager  |

All scanners publish SARIF to the repo's **Security → Code scanning** tab.
Findings are visible even when a step is non-gating.

**Recommended repo hardening (one-time):** enable branch protection on `main`
(require the `security`, `codeql`, and per-component checks), enable "Require
signed commits", and add a **Cosign verification** admission policy (e.g.
Kyverno/Sigstore policy-controller) so the cluster only runs signed images.

## Local validation

```bash
helm template garden deploy/charts/app \
  -f deploy/values/backend.yaml -f deploy/envs/dev/backend.yaml
helm template garden deploy/charts/timescaledb \
  -f deploy/values/timescaledb.yaml -f deploy/envs/dev/timescaledb.yaml
```
