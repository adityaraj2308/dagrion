FROM python:3.12-slim
WORKDIR /app
COPY sdk/python /sdk
RUN pip install --no-cache-dir /sdk
COPY workers/python /app
ENV PYTHONUNBUFFERED=1
CMD ["python", "examples.py"]
