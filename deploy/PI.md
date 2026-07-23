# Running GardenThermal on a Raspberry Pi 5 with k3s + Argo CD

This runs the full stack on a **Raspberry Pi 5 (arm64)** using **k3s** (a
lightweight, single-binary Kubernetes) and **Argo CD** (GitOps), via the `pi`
env overlays in `deploy/envs/pi/`. It reuses everything from the local setup;
the only differences are:

| Concern       | local (kind) | pi (k3s)      |
|---------------|--------------|---------------|
| storageClass  | `standard`   | `local-path`  |
| ingressClass  | `nginx`      | `traefik`     |
| image tag     | `:local`     | `:pi`         |

> Prefer the simplest path? `docker compose up -d` on the Pi also works with no
> changes — it builds arm64 images natively. This guide is the k3s/GitOps path.

## Hardware assumptions
- Raspberry Pi 5 (4 GB min, **8 GB recommended**), Active Cooler.
- **NVMe SSD (2242 M-key)** on the official M.2 HAT+ — put the OS *and* the DB on it.
- Wired Gigabit Ethernet.

## 0. Flash & prepare the Pi
- Flash **Raspberry Pi OS Lite (64-bit)** to the NVMe SSD (Raspberry Pi Imager;
  set hostname, enable SSH, configure user in the imager).
- Boot, then SSH in and update:
  ```bash
  sudo apt update && sudo apt full-upgrade -y && sudo reboot
  ```
- Note the Pi's LAN IP (`hostname -I`) — you'll need it below. Give it a DHCP
  reservation on your router so it never changes.

## 1. Install k3s (bundles Traefik ingress + local-path storage)
```bash
curl -sfL https://get.k3s.io | sh -
# make kubectl usable without sudo:
mkdir -p ~/.kube && sudo cp /etc/rancher/k3s/k3s.yaml ~/.kube/config
sudo chown $USER ~/.kube/config && export KUBECONFIG=~/.kube/config
kubectl get nodes          # should show the node Ready
kubectl get sc             # should list 'local-path (default)'
```

## 2. Get the code onto the Pi
```bash
git clone https://github.com/byhargau/GardenTemprature.git
cd GardenTemprature
```

## 3. Build the arm64 images and import them into k3s
k3s uses **containerd** (not Docker), so we build then import. Install Docker
(or use `nerdctl`/`buildah`) to build:
```bash
curl -fsSL https://get.docker.com | sh && sudo usermod -aG docker $USER
# log out/in so the docker group applies, then:

for c in backend frontend sensors grafana; do
  case $c in
    backend)  ctx=backend ;;  frontend) ctx=frontend ;;
    sensors)  ctx=sensors ;;  grafana)  ctx=grafana ;;
  esac
  docker build -t ghcr.io/byhargau/garden-$c:pi $ctx
done
docker build -t ghcr.io/byhargau/garden-db-migrate:pi db

# import each image into the k3s containerd namespace:
for c in backend frontend sensors grafana db-migrate; do
  docker save ghcr.io/byhargau/garden-$c:pi | sudo k3s ctr images import -
done
```
(The `timescale/timescaledb` image is pulled from Docker Hub automatically.)

> Alternative: push the `:pi` images to GHCR and let k3s pull them. Then make the
> GHCR packages public, or add an image pull secret to the `garden-pi` namespace.

## 4. Set your Pi's IP in the ingress hosts
Edit `deploy/envs/pi/frontend.yaml` and `deploy/envs/pi/grafana.yaml` and replace
`192.168.1.100` with your Pi's LAN IP (from step 0). `nip.io` makes
`garden.<ip>.nip.io` resolve to `<ip>` with no DNS/hosts setup.

If you deploy via Argo (below), commit & push this change so Argo picks it up:
```bash
git add deploy/envs/pi && git commit -m "pi: set LAN IP" && git push
```

## 5. Install Argo CD and deploy the `pi` env
```bash
kubectl create namespace argocd
kubectl apply -n argocd -f https://raw.githubusercontent.com/argoproj/argo-cd/stable/manifests/install.yaml
kubectl wait -n argocd --for=condition=available deploy/argocd-repo-server --timeout=300s

kubectl apply -f deploy/argocd/project.yaml
kubectl apply -f deploy/argocd/pi.yaml
```
(If the repo is private, add repo credentials to Argo first.)

Watch it come up:
```bash
kubectl get applications -n argocd
kubectl get pods -n garden-pi -w
```

> Alternative without Argo (pure Helm) — after editing the IP locally:
> ```bash
> kubectl create namespace garden-pi
> helm install timescaledb deploy/charts/timescaledb -n garden-pi -f deploy/values/timescaledb.yaml -f deploy/envs/pi/timescaledb.yaml
> helm install backend  deploy/charts/app -n garden-pi -f deploy/values/backend.yaml  -f deploy/envs/pi/backend.yaml
> helm install frontend deploy/charts/app -n garden-pi -f deploy/values/frontend.yaml -f deploy/envs/pi/frontend.yaml
> helm install sensors  deploy/charts/app -n garden-pi -f deploy/values/sensors.yaml  -f deploy/envs/pi/sensors.yaml
> helm install grafana  deploy/charts/app -n garden-pi -f deploy/values/grafana.yaml  -f deploy/envs/pi/grafana.yaml
> ```

## 6. Open the apps (from any device on your LAN)
Traefik serves on the Pi's ports 80/443:
- Frontend: `http://garden.<pi-ip>.nip.io`   (login `demo` / `demo12345`)
- Grafana:  `http://grafana.<pi-ip>.nip.io`   (login `admin` / `admin`)

Your real ESP32 sensors can now POST to `http://garden.<pi-ip>.nip.io/api/...`
with their device API key. The in-cluster `sensors` Deployment also generates
demo data every 60s.

## 7. Useful ops
```bash
kubectl logs -n garden-pi deploy/backend -f
kubectl get pvc -n garden-pi                 # timescaledb PVC on local-path (NVMe)
sudo systemctl status k3s
```

---
### Notes
- **Data lives on the NVMe SSD** via the `local-path` provisioner
  (`/var/lib/rancher/k3s/storage`). Keep OS + data on the SSD, not the SD card.
- **Updating an image:** rebuild, re-import (step 3) with a new tag, bump the tag
  in `deploy/envs/pi/<component>.yaml`, push → Argo redeploys.
- **Secrets:** these overlays use plain, non-secret placeholder credentials for a
  home LAN. For anything internet-exposed, switch to real secrets + TLS.
