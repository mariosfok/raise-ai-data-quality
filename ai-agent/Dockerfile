# Use official lightweight Python 3.12 Linux image
FROM python:3.12-slim

# Prevent Python from writing .pyc files and buffer-delaying logs
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

# Set the working directory inside the container
WORKDIR /app

# Copy and install dependencies first so Docker caches this layer
# unless requirements.txt changes
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

# Copy the rest of the AI agent source code
COPY . .

# Document the port FastAPI/Uvicorn listens on
EXPOSE 8001

# Bind to 0.0.0.0 so other containers (like Spring Boot) can connect to this service
CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8001"]
