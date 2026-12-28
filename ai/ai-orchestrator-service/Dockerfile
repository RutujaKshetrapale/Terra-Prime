FROM python:3.12-slim

RUN addgroup --system terraprime && adduser --system --ingroup terraprime terraprime
WORKDIR /app

COPY pyproject.toml .
RUN pip install --no-cache-dir .

COPY app ./app

USER terraprime
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
