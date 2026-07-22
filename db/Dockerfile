# Schema migration image for the db component's CI/CD flow.
# Bundles the idempotent init SQL and applies it via psql (run as an Argo
# CD PreSync Job). Single source of truth for the schema.
FROM postgres:18-alpine
COPY init/ /migrations/
COPY migrate/apply.sh /usr/local/bin/apply.sh
RUN chmod +x /usr/local/bin/apply.sh
ENTRYPOINT ["/usr/local/bin/apply.sh"]
