FROM python:3.12-slim
RUN useradd --create-home --uid 10001 selam
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app ./app
USER selam
EXPOSE 8000
ENV TZ=Africa/Addis_Ababa
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
