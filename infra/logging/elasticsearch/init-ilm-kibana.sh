#!/bin/sh
set -eu

ES_URL="${ELASTICSEARCH_URL:-http://elasticsearch:9200}"
KIBANA_URL="${KIBANA_URL:-http://kibana:5601}"

echo "Creating Elasticsearch ILM policy: library-logs-7d-policy"
curl -fsS -X PUT "${ES_URL}/_ilm/policy/library-logs-7d-policy" \
    -H "Content-Type: application/json" \
    -d '{
  "policy": {
    "phases": {
      "hot": {
        "actions": {}
      },
      "delete": {
        "min_age": "7d",
        "actions": {
          "delete": {}
        }
      }
    }
  }
}' >/dev/null

echo "Creating Elasticsearch index template: library-logs-template"
curl -fsS -X PUT "${ES_URL}/_index_template/library-logs-template" \
    -H "Content-Type: application/json" \
    -d '{
  "index_patterns": ["library-logs-*"],
  "template": {
    "settings": {
      "number_of_shards": 1,
      "number_of_replicas": 0,
      "index.lifecycle.name": "library-logs-7d-policy"
    },
    "mappings": {
      "properties": {
        "correlationId": { "type": "keyword" },
        "service": { "type": "keyword" },
        "level": { "type": "keyword" },
        "logger": { "type": "keyword" },
        "message": { "type": "text" }
      }
    }
  }
}' >/dev/null

echo "Ensuring Kibana Data View: library-logs-*"
HTTP_CODE="$(curl -s -o /tmp/kibana_dv.json -w "%{http_code}" \
    -X POST "${KIBANA_URL}/api/data_views/data_view" \
    -H "kbn-xsrf: true" \
    -H "Content-Type: application/json" \
    -d '{
  "data_view": {
    "id": "library-logs-data-view",
    "title": "library-logs-*",
    "name": "Library Logs",
    "timeFieldName": "@timestamp"
  }
}')"

if [ "${HTTP_CODE}" -eq 200 ] || [ "${HTTP_CODE}" -eq 400 ] || [ "${HTTP_CODE}" -eq 409 ]; then
    echo "Kibana Data View ready (HTTP ${HTTP_CODE})."
else
    echo "ERROR: Failed to create Kibana Data View (HTTP ${HTTP_CODE})" >&2
    cat /tmp/kibana_dv.json >&2
    exit 1
fi

echo "EFK ILM policy, index template, and Kibana Data View initialized successfully."
