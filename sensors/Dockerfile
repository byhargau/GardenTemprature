FROM python:3.12-slim
WORKDIR /app
COPY simulate_sensors.py .
# Backend URL and cadence are provided via environment in docker-compose.
ENTRYPOINT ["python", "-u", "simulate_sensors.py"]
