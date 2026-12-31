FROM node:20-bookworm-slim AS node_runtime

FROM python:3.12-slim-bookworm

COPY --from=node_runtime /usr/local/bin/node /usr/local/bin/node

RUN groupadd --gid 10001 worker && useradd --uid 10001 --gid 10001 --create-home worker

WORKDIR /app

COPY package.json ./
COPY --from=node_runtime /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -sf /usr/local/lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm && \
    npm install --omit=dev --no-audit --no-fund && \
    rm -rf /root/.npm /usr/local/lib/node_modules/npm /usr/local/bin/npm

COPY pyproject.toml ./
COPY polyglot_parser_worker ./polyglot_parser_worker
COPY node ./node

RUN pip install --no-cache-dir .

USER 10001:10001
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    WORKER_DISABLE_OUTBOUND_SOCKETS=true

EXPOSE 8090
CMD ["uvicorn", "polyglot_parser_worker.main:app", "--host", "0.0.0.0", "--port", "8090"]
