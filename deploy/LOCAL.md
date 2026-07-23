# Running GardenThermal on local Kubernetes (kind) with Argo CD + GHCR

This is the **vanilla-Kubernetes** path (no OpenShift, no AWS). It runs the full
stack on a local [kind](https://kind.sigs.k8s.io/) cluster, deployed via **Argo
CD** (GitOps) using the `local` env overlays in `deploy/envs/local/`.

> Just want to *see* Grafana with the least effort? `docker compose up -d` at the
> repo root is simpler. This guide is for exercising the **GitOps** flow.

## 0. Prerequisites (Windows / PowerShell)
```powershell
winget install Docker.DockerDesktop      # then start Docker Desktop
winget install Kubernetes.kubectl
winget install Kubernetes.kind
winget install Helm.Helm
```
Verify: `docker version`, `kubectl version --client`, `kind version`, `helm version`.

## 1. Create a kind cluster with ingress ports mapped
Save as `kind-config.yaml`:
```yaml
kind: Cluster
apiVersion: kind.x-k8s.io/v1alpha4
nodes:
  - role: control-plane
    kubeadmConfigPatches:
      - |
        kind: InitConfiguration
        nodeRegistration:
          kubeletExtraArgs:
            node-labels: "ingress-ready=true"
    extraPortMappings:
      - { containerPort: 80,  hostPort: 80,  protocol: TCP }
      - { containerPort: 443, hostPort: 443, protocol: TCP }
```
```powershell
kind create cluster --name garden --config kind-config.yaml
```

## 2. Install the ingress-nginx controller (kind build)
```powershell
kubectl apply -f https://raw.githubusercontent.com/kubernetes/ingress-nginx/main/deploy/static/provider/kind/deploy.yaml
kubectl wait --namespace ingress-nginx --for=condition=Ready pod `
  --selector=app.kubernetes.io/component=controller --timeout=180s
```

## 3. Build the images and load them into kind
The `local` overlays use `:local` tags with `pullPolicy: IfNotPresent`, so kind
uses locally-loaded images (no registry needed for a first run).
```powershell
docker build -t ghcr.io/byhargau/garden-backend:local     backend
docker build -t ghcr.io/byhargau/garden-frontend:local    frontend
docker build -t ghcr.io/byhargau/garden-sensors:local     sensors
docker build -t ghcr.io/byhargau/garden-grafana:local     grafana
docker build -t ghcr.io/byhargau/garden-db-migrate:local  db

foreach ($c in 'backend','frontend','sensors','grafana','db-migrate') {
  kind load docker-image "ghcr.io/byhargau/garden-$c:local" --name garden
}
```
(The `timescaledb` image is pulled from Docker Hub automatically.)

## 4. Install Argo CD
```powershell
kubectl create namespace argocd
kubectl apply -n argocd -f https://raw.githubusercontent.com/argoproj/argo-cd/stable/manifests/install.yaml
kubectl wait -n argocd --for=condition=available deploy/argocd-repo-server --timeout=180s
```

## 5. Point Argo CD at this repo and deploy the `local` env
Argo needs read access to the git repo. If `byhargau/GardenTemprature` is
**private**, add credentials first (Argo UI → Settings → Repositories, or
`argocd repo add`). If it's public, skip that.
```powershell
kubectl apply -f deploy/argocd/project.yaml
kubectl apply -f deploy/argocd/local.yaml
```
Argo creates the `garden-local` namespace and syncs backend, frontend, sensors,
grafana, and timescaledb (a PreSync job applies the DB migrations first).

Watch it:
```powershell
kubectl get applications -n argocd
kubectl get pods -n garden-local -w
```

> **Alternative without Argo (pure Helm), for quick validation:**
> ```powershell
> kubectl create namespace garden-local
> helm install backend     deploy/charts/app         -n garden-local -f deploy/values/backend.yaml     -f deploy/envs/local/backend.yaml
> helm install timescaledb deploy/charts/timescaledb -n garden-local -f deploy/values/timescaledb.yaml -f deploy/envs/local/timescaledb.yaml
> # ...repeat for frontend, sensors, grafana
> ```

## 6. Open the apps
`*.127.0.0.1.nip.io` resolves to 127.0.0.1, so no hosts-file edits are needed:
- Frontend: http://garden.127.0.0.1.nip.io  (login `demo` / `demo12345`)
- Grafana:  http://grafana.127.0.0.1.nip.io  (login `admin` / `admin`)

The sensors Deployment posts a reading per zone every 60s (API key
`gt_demo_device_key`), so Grafana panels populate within a couple of minutes.

## 7. Tear down
```powershell
kind delete cluster --name garden
```

---
### Notes / differences from the AWS/OpenShift path
- **Registry:** images use GHCR (`ghcr.io/byhargau/garden-*`). CI (`_build-push.yml`)
  pushes there with `GITHUB_TOKEN`. For Argo to *pull* from GHCR (instead of
  `kind load`), make the packages public or add an image pull secret.
- **Ingress vs Route:** the chart now has both; `local` uses `ingress.enabled`.
- **Secrets:** External Secrets is replaced locally by a plain Secret
  (timescaledb) and ConfigMap values (backend/grafana). Do **not** use these
  placeholder values outside local dev.
- **storageClass:** `standard` (kind default) instead of `gp3`.
