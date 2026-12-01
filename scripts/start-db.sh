#!/usr/bin/env bash
# Starts both PostgreSQL databases and waits until they accept connections.
cd "$(dirname "$0")/.." && docker compose up -d --wait
