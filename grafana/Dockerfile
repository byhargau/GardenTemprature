# Grafana image with GardenThermal provisioning baked in (datasource, dashboards,
# alert rules). Deployed via the generic 'app' Helm chart. Runtime secrets
# (DB creds, alert tokens) are injected as env from External Secrets.
FROM grafana/grafana:13.1.1
COPY provisioning/ /etc/grafana/provisioning/
COPY dashboards/ /var/lib/grafana/dashboards/
