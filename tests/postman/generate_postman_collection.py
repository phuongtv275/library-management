#!/usr/bin/env python3
"""Generate importable Postman Collection v2.1 & Environment JSON for all 5 MVP features.

Covers TC-01 through TC-24 from tests/scenerios/e2e-all-features.md.
Uses Python standard library only. Optionally uploads directly to Postman Cloud API.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path
from typing import Any

COLLECTION_SCHEMA = "https://schema.getpostman.com/json/collection/v2.1.0/collection.json"
POSTMAN_API_BASE = "https://api.getpostman.com"

SLEEP_2S_SCRIPT = [
    "// Chờ Kafka consumer xử lý bất đồng bộ (2 giây)",
    "setTimeout(function () {}, 2000);",
]


def new_id() -> str:
    return str(uuid.uuid4())


def folder_item(
    name: str,
    description: str,
    items: list[dict[str, Any]],
) -> dict[str, Any]:
    return {
        "name": name,
        "description": description,
        "item": items,
    }


def number_requests(requests: list[dict[str, Any]]) -> list[dict[str, Any]]:
    numbered: list[dict[str, Any]] = []
    for idx, item in enumerate(requests, start=1):
        clean_name = re.sub(r"^TC-\d+[a-z]?:\s*", "", item["name"])
        numbered.append({**item, "name": f"{idx:02d}. {clean_name}"})
    return numbered


def header(key: str, value: str) -> dict[str, str]:
    return {"key": key, "value": value, "type": "text"}


def json_headers(*extra: dict[str, str]) -> list[dict[str, str]]:
    return [header("Content-Type", "application/json"), *extra]


def make_url(
    raw_path: str,
    *,
    base_var: str = "baseUrl",
    query: list[tuple[str, str]] | None = None,
) -> dict[str, Any]:
    normalized = "/" + raw_path.strip("/") if raw_path.strip("/") else ""
    if normalized and not normalized.startswith("/actuator") and not normalized.startswith("/api/"):
        normalized = f"/api/v1{normalized}"
    path_parts = [p for p in normalized.strip("/").split("/") if p]
    raw = f"{{{{{base_var}}}}}"
    if path_parts:
        raw += "/" + "/".join(path_parts)
    query_list = [{"key": k, "value": v} for k, v in (query or [])]
    if query_list:
        raw += "?" + "&".join(f"{item['key']}={item['value']}" for item in query_list)
    return {
        "raw": raw,
        "host": [f"{{{{{base_var}}}}}"],
        "path": path_parts,
        "query": query_list,
    }


def event_block(listen: str, lines: list[str]) -> dict[str, Any]:
    return {
        "listen": listen,
        "script": {
            "type": "text/javascript",
            "exec": lines,
        },
    }


def req_item(
    name: str,
    method: str,
    path: str,
    *,
    base_var: str = "baseUrl",
    query: list[tuple[str, str]] | None = None,
    headers: list[dict[str, str]] | None = None,
    body: dict[str, Any] | None = None,
    prerequest: list[str] | None = None,
    tests: list[str] | None = None,
    description: str = "",
) -> dict[str, Any]:
    request: dict[str, Any] = {
        "method": method,
        "header": headers or [],
        "url": make_url(path, base_var=base_var, query=query),
        "description": description or f"{name} ({method} {path}).",
    }
    if body is not None:
        request["body"] = {
            "mode": "raw",
            "raw": json.dumps(body, ensure_ascii=False, indent=2),
            "options": {"raw": {"language": "json"}},
        }
    events: list[dict[str, Any]] = []
    if prerequest:
        events.append(event_block("prerequest", prerequest))
    if tests:
        events.append(event_block("test", tests))
    return {
        "name": name,
        "event": events,
        "request": request,
        "response": [],
    }


def build_environment() -> dict[str, Any]:
    values = [
        ("baseUrl", "http://localhost:8080", "default", True),
        ("book1", "10000000-0000-0000-0000-000000000001", "default", True),
        ("book2", "10000000-0000-0000-0000-000000000002", "default", True),
        ("memberActive", "20000000-0000-0000-0000-000000000001", "default", True),
        ("memberSuspended", "20000000-0000-0000-0000-000000000002", "default", True),
        ("newBookId", "", "default", True),
        ("newMemberId", "", "default", True),
        ("loanB1Id", "", "default", True),
        ("loanB1DueDate", "", "default", True),
        ("lateReturnAt", "", "default", True),
        ("fineId", "", "default", True),
        ("ontimeLoanId", "", "default", True),
        ("reminderLoanId", "", "default", True),
    ]
    return {
        "id": new_id(),
        "name": "Library Management - Local",
        "values": [
            {"key": k, "value": v, "type": t, "enabled": enabled}
            for k, v, t, enabled in values
        ],
        "_postman_variable_scope": "environment",
    }


def build_collection() -> dict[str, Any]:
    phase1 = {
        "name": "Phase 1 — F1: Catalog & Inventory",
        "description": "TC-01 đến TC-04: Tìm kiếm sách, tạo sách, thêm bản sao, chặn trùng & validation.",
        "item": [
            req_item(
                "TC-01a: List Books (no q)",
                "GET",
                "/books",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('PagedResponse structure', () => {",
                    "  pm.expect(body).to.have.all.keys('content', 'page', 'size', 'totalElements', 'totalPages');",
                    "  pm.expect(body.totalElements).to.be.at.least(2);",
                    "});",
                ],
            ),
            req_item(
                "TC-01b: Search Books (q=Clean)",
                "GET",
                "/books",
                query=[("q", "Clean"), ("page", "0"), ("size", "20")],
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('Finds Clean Architecture', () => {",
                    "  pm.expect(body.content.some(b => b.id === pm.environment.get('book1'))).to.be.true;",
                    "});",
                ],
            ),
            req_item(
                "TC-01c: Get Book 1 Detail",
                "GET",
                "/books/{{book1}}",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('Matches book1 id', () => pm.expect(pm.response.json().id).to.eql(pm.environment.get('book1')));",
                ],
            ),
            req_item(
                "TC-02a: Book 1 Availability (1/1)",
                "GET",
                "/inventory/books/{{book1}}/availability",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('1/1 available', () => {",
                    "  pm.expect(body.totalCopies).to.eql(1);",
                    "  pm.expect(body.availableCopies).to.eql(1);",
                    "});",
                ],
            ),
            req_item(
                "TC-02b: Book 2 Availability (3/3)",
                "GET",
                "/inventory/books/{{book2}}/availability",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('3/3 available', () => {",
                    "  pm.expect(body.totalCopies).to.eql(3);",
                    "  pm.expect(body.availableCopies).to.eql(3);",
                    "});",
                ],
            ),
            req_item(
                "TC-03a: Create New Book (DDIA)",
                "POST",
                "/books",
                headers=json_headers(),
                body={
                    "isbn": "978-1491973899",
                    "title": "Designing Data-Intensive Applications",
                    "author": "Martin Kleppmann",
                    "category": "Distributed Systems",
                    "publishedYear": 2017,
                },
                tests=[
                    "pm.test('Status 201', () => pm.response.to.have.status(201));",
                    "const body = pm.response.json();",
                    "pm.environment.set('newBookId', body.id);",
                    "pm.test('Saved newBookId', () => pm.expect(body.id).to.be.a('string').and.not.empty);",
                ],
            ),
            req_item(
                "TC-03b: Create Duplicate ISBN (409)",
                "POST",
                "/books",
                headers=json_headers(),
                body={
                    "isbn": "978-1491973899",
                    "title": "Duplicate ISBN Book",
                    "author": "Martin Kleppmann",
                    "category": "Distributed Systems",
                    "publishedYear": 2017,
                },
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                    "pm.test('duplicate-resource', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/duplicate-resource'));",
                ],
            ),
            req_item(
                "TC-03c: Add Copy DDIA-001",
                "POST",
                "/inventory/copies",
                headers=json_headers(),
                body={"bookId": "{{newBookId}}", "copyCode": "DDIA-001"},
                tests=[
                    "pm.test('Status 201', () => pm.response.to.have.status(201));",
                ],
            ),
            req_item(
                "TC-03d: Add Duplicate Copy DDIA-001 (409)",
                "POST",
                "/inventory/copies",
                headers=json_headers(),
                body={"bookId": "{{newBookId}}", "copyCode": "DDIA-001"},
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                    "pm.test('duplicate-resource', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/duplicate-resource'));",
                ],
            ),
            req_item(
                "TC-03e: New Book Availability (1/1)",
                "GET",
                "/inventory/books/{{newBookId}}/availability",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('1/1 available', () => {",
                    "  pm.expect(body.totalCopies).to.eql(1);",
                    "  pm.expect(body.availableCopies).to.eql(1);",
                    "});",
                ],
            ),
            req_item(
                "TC-04a: Get Unknown Book (404)",
                "GET",
                "/books/99999999-9999-9999-9999-999999999999",
                tests=[
                    "pm.test('Status 404', () => pm.response.to.have.status(404));",
                    "pm.test('resource-not-found', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/resource-not-found'));",
                ],
            ),
            req_item(
                "TC-04b: Create Book Invalid Body (400)",
                "POST",
                "/books",
                headers=json_headers(),
                body={"isbn": "", "title": ""},
                tests=[
                    "pm.test('Status 400', () => pm.response.to.have.status(400));",
                    "const body = pm.response.json();",
                    "pm.test('validation-error with errors map', () => {",
                    "  pm.expect(body.type).to.eql('https://library.local/errors/validation-error');",
                    "  pm.expect(body.errors).to.be.an('object');",
                    "});",
                ],
            ),
        ],
    }

    phase2 = {
        "name": "Phase 2 — F2: Member, Borrow, Idempotency & Locking",
        "description": "TC-05 đến TC-11: Độc giả, đổi trạng thái thẻ, Idempotency-Key, hết bản sao, hạn mức & race condition.",
        "item": [
            req_item(
                "TC-05a: Create Member MEM-003 (max 2)",
                "POST",
                "/members",
                headers=json_headers(),
                body={
                    "memberCode": "MEM-003",
                    "fullName": "Lê Văn C",
                    "email": "levanc@library.local",
                    "maxActiveLoans": 2,
                },
                tests=[
                    "pm.test('Status 201', () => pm.response.to.have.status(201));",
                    "const body = pm.response.json();",
                    "pm.environment.set('newMemberId', body.id);",
                    "pm.test('Saved newMemberId', () => pm.expect(body.id).to.be.a('string').and.not.empty);",
                ],
            ),
            req_item(
                "TC-05b: Create Duplicate Member (409)",
                "POST",
                "/members",
                headers=json_headers(),
                body={
                    "memberCode": "MEM-003",
                    "fullName": "Dup",
                    "email": "levanc@library.local",
                    "maxActiveLoans": 2,
                },
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                ],
            ),
            req_item(
                "TC-05c: Suspend MEM-003",
                "PATCH",
                "/members/{{newMemberId}}/status",
                headers=json_headers(),
                body={"cardStatus": "SUSPENDED"},
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('SUSPENDED', () => pm.expect(pm.response.json().cardStatus).to.eql('SUSPENDED'));",
                ],
            ),
            req_item(
                "TC-05d: Reactivate MEM-003",
                "PATCH",
                "/members/{{newMemberId}}/status",
                headers=json_headers(),
                body={"cardStatus": "ACTIVE"},
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('ACTIVE', () => pm.expect(pm.response.json().cardStatus).to.eql('ACTIVE'));",
                ],
            ),
            req_item(
                "TC-06a: Borrow Missing Idempotency-Key (400)",
                "POST",
                "/loans",
                headers=json_headers(),
                body={"memberId": "{{memberActive}}", "bookId": "{{book1}}", "loanDays": 7},
                tests=[
                    "pm.test('Status 400', () => pm.response.to.have.status(400));",
                ],
            ),
            req_item(
                "TC-06b: Borrow Invalid loanDays=99 (400)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-invalid-days")),
                body={"memberId": "{{memberActive}}", "bookId": "{{book1}}", "loanDays": 99},
                tests=[
                    "pm.test('Status 400', () => pm.response.to.have.status(400));",
                    "pm.test('validation-error', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/validation-error'));",
                ],
            ),
            req_item(
                "TC-06c: Borrow Suspended Member (422)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-suspended-01")),
                body={"memberId": "{{memberSuspended}}", "bookId": "{{book1}}", "loanDays": 7},
                tests=[
                    "pm.test('Status 422', () => pm.response.to.have.status(422));",
                    "pm.test('business-rule-violation', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/business-rule-violation'));",
                ],
            ),
            req_item(
                "TC-07a: Borrow Book 1 (201)",
                "POST",
                "/loans",
                headers=json_headers(
                    header("Idempotency-Key", "e2e-loan-b1-01"),
                    header("X-Correlation-Id", "trace-e2e-borrow-01"),
                ),
                body={"memberId": "{{memberActive}}", "bookId": "{{book1}}", "loanDays": 7},
                tests=[
                    "pm.test('Status 201', () => pm.response.to.have.status(201));",
                    "pm.test('Echo X-Correlation-Id', () => pm.expect(pm.response.headers.get('X-Correlation-Id')).to.eql('trace-e2e-borrow-01'));",
                    "const body = pm.response.json();",
                    "pm.environment.set('loanB1Id', body.loanId);",
                    "pm.test('Status ACTIVE', () => pm.expect(body.status).to.eql('ACTIVE'));",
                ],
            ),
            req_item(
                "TC-07b: Book 1 Availability After Borrow (0/1)",
                "GET",
                "/inventory/books/{{book1}}/availability",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('0 available', () => pm.expect(pm.response.json().availableCopies).to.eql(0));",
                ],
            ),
            req_item(
                "TC-08a: Idempotency Replay Same Payload (201)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-loan-b1-01")),
                body={"memberId": "{{memberActive}}", "bookId": "{{book1}}", "loanDays": 7},
                tests=[
                    "pm.test('Status 201', () => pm.response.to.have.status(201));",
                    "pm.test('Same loanId replayed', () => pm.expect(pm.response.json().loanId).to.eql(pm.environment.get('loanB1Id')));",
                ],
            ),
            req_item(
                "TC-08b: Idempotency Conflict Different Payload (409)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-loan-b1-01")),
                body={"memberId": "{{memberActive}}", "bookId": "{{book1}}", "loanDays": 14},
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                    "pm.test('idempotency-conflict', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/idempotency-conflict'));",
                ],
            ),
            req_item(
                "TC-09: Borrow Book 1 Out Of Stock (409)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-loan-b1-02")),
                body={"memberId": "{{memberActive}}", "bookId": "{{book1}}", "loanDays": 7},
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                    "pm.test('out-of-stock', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/out-of-stock'));",
                ],
            ),
            req_item(
                "TC-10a: MEM-003 Borrow Book 2 #1 (loanDays=14)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-m3-loan-1")),
                body={"memberId": "{{newMemberId}}", "bookId": "{{book2}}", "loanDays": 14},
                tests=["pm.test('Status 201', () => pm.response.to.have.status(201));"],
            ),
            req_item(
                "TC-10b: MEM-003 Borrow Book 2 #2 (loanDays=14)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-m3-loan-2")),
                body={"memberId": "{{newMemberId}}", "bookId": "{{book2}}", "loanDays": 14},
                tests=["pm.test('Status 201', () => pm.response.to.have.status(201));"],
            ),
            req_item(
                "TC-10c: MEM-003 Exceeds Max Active Loans (422)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-m3-loan-3")),
                body={"memberId": "{{newMemberId}}", "bookId": "{{book2}}", "loanDays": 14},
                tests=[
                    "pm.test('Status 422', () => pm.response.to.have.status(422));",
                    "pm.test('business-rule-violation', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/business-rule-violation'));",
                ],
            ),
            req_item(
                "TC-10d: Borrow DDIA-001 Copy #1 (201)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-race-01")),
                body={"memberId": "{{memberActive}}", "bookId": "{{newBookId}}", "loanDays": 14},
                description=(
                    "Postman Collection Runner chạy tuần tự nên TC-10d nhận 201 và TC-10e nhận 409 out-of-stock. "
                    "Để kiểm thử race condition song song thực sự, hãy dùng bash `&` + `wait` trong "
                    "tests/scenerios/e2e-all-features.md."
                ),
                tests=["pm.test('Status 201', () => pm.response.to.have.status(201));"],
            ),
            req_item(
                "TC-10e: Borrow DDIA-001 Copy #2 (409 out-of-stock)",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-race-02")),
                body={"memberId": "{{memberActive}}", "bookId": "{{newBookId}}", "loanDays": 14},
                description="Xem ghi chú song song tại TC-10d.",
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                    "pm.test('out-of-stock', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/out-of-stock'));",
                ],
            ),
            req_item(
                "TC-11: Get Active Loans for MEM-001 (2 loans)",
                "GET",
                "/loans",
                query=[("memberId", "{{memberActive}}")],
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('Has 2 active loans', () => {",
                    "  pm.expect(body).to.have.lengthOf(2);",
                    "  pm.expect(body.every(l => l.status === 'ACTIVE')).to.be.true;",
                    "});",
                ],
            ),
        ],
    }

    phase3 = {
        "name": "Phase 3 — F3: Loan Renewal",
        "description": "TC-12 đến TC-14: Gia hạn tối đa 2 lần (+7 ngày mỗi lần), chặn lần 3 & 404.",
        "item": [
            req_item(
                "TC-12: Renew Book 1 Loan #1",
                "PUT",
                "/loans/{{loanB1Id}}/renew",
                headers=[header("X-Correlation-Id", "trace-e2e-renew-01")],
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('Echo X-Correlation-Id', () => pm.expect(pm.response.headers.get('X-Correlation-Id')).to.eql('trace-e2e-renew-01'));",
                    "pm.test('renewCount = 1', () => pm.expect(pm.response.json().renewCount).to.eql(1));",
                ],
            ),
            req_item(
                "TC-13: Renew Book 1 Loan #2",
                "PUT",
                "/loans/{{loanB1Id}}/renew",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('renewCount = 2', () => pm.expect(body.renewCount).to.eql(2));",
                    "pm.environment.set('loanB1DueDate', body.dueDate);",
                    "const late = new Date(Date.parse(body.dueDate) + 3 * 86400000).toISOString();",
                    "pm.environment.set('lateReturnAt', late);",
                ],
            ),
            req_item(
                "TC-14a: Renew Book 1 Loan #3 (422)",
                "PUT",
                "/loans/{{loanB1Id}}/renew",
                tests=[
                    "pm.test('Status 422', () => pm.response.to.have.status(422));",
                    "pm.test('business-rule-violation', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/business-rule-violation'));",
                ],
            ),
            req_item(
                "TC-14b: Renew Unknown Loan (404)",
                "PUT",
                "/loans/99999999-9999-9999-9999-999999999999/renew",
                tests=[
                    "pm.test('Status 404', () => pm.response.to.have.status(404));",
                    "pm.test('resource-not-found', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/resource-not-found'));",
                ],
            ),
        ],
    }

    phase4 = {
        "name": "Phase 4 — F4: Overdue Return -> Kafka -> Fine -> Notification",
        "description": "TC-15 đến TC-18: Trả sách quá hạn 3 ngày, xác minh Kafka fine & notification, chặn trả trùng & trả đúng hạn.",
        "item": [
            req_item(
                "TC-15a: Return Book 1 Late by 3 Days",
                "POST",
                "/loans/{{loanB1Id}}/return",
                headers=json_headers(header("X-Correlation-Id", "trace-e2e-return-late-01")),
                body={"simulatedReturnedAt": "{{lateReturnAt}}"},
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('Echo X-Correlation-Id', () => pm.expect(pm.response.headers.get('X-Correlation-Id')).to.eql('trace-e2e-return-late-01'));",
                    "pm.test('Status RETURNED', () => pm.expect(pm.response.json().status).to.eql('RETURNED'));",
                ],
            ),
            req_item(
                "TC-15b: Book 1 Availability Restored (1/1)",
                "GET",
                "/inventory/books/{{book1}}/availability",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('1 available', () => pm.expect(pm.response.json().availableCopies).to.eql(1));",
                ],
            ),
            req_item(
                "TC-16a: Verify Fine Created via Kafka",
                "GET",
                "/fines",
                query=[("memberId", "{{memberActive}}")],
                prerequest=SLEEP_2S_SCRIPT,
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "pm.test('1 unpaid fine of 15000 VND (3 days)', () => {",
                    "  pm.expect(body).to.have.lengthOf(1);",
                    "  pm.expect(body[0].overdueDays).to.eql(3);",
                    "  pm.expect(Number(body[0].amount)).to.eql(15000);",
                    "  pm.expect(body[0].status).to.eql('UNPAID');",
                    "  pm.expect(body[0].paidAt).to.be.null;",
                    "});",
                    "pm.environment.set('fineId', body[0].id);",
                ],
            ),
            req_item(
                "TC-16b: Verify FINE_CREATED Notification & Correlation ID",
                "GET",
                "/notifications",
                query=[("memberId", "{{memberActive}}")],
                description=(
                    "Kiểm tra thêm processed_events trên PostgreSQL:\n"
                    "- docker exec postgres psql -U fine_user -d fine_db -c \"SELECT count(*) FROM processed_events;\"\n"
                    "- docker exec postgres psql -U notification_user -d notification_db -c \"SELECT count(*) FROM processed_events;\""
                ),
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "const fineId = pm.environment.get('fineId');",
                    "const match = body.find(n => n.type === 'FINE_CREATED' && n.referenceId === fineId);",
                    "pm.test('FINE_CREATED notification matches correlationId', () => {",
                    "  pm.expect(match).to.be.an('object');",
                    "  pm.expect(match.status).to.eql('SENT');",
                    "  pm.expect(match.correlationId).to.eql('trace-e2e-return-late-01');",
                    "});",
                ],
            ),
            req_item(
                "TC-17a: Duplicate Return (409)",
                "POST",
                "/loans/{{loanB1Id}}/return",
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                    "pm.test('state-conflict', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/state-conflict'));",
                ],
            ),
            req_item(
                "TC-17b: Renew Returned Loan (422)",
                "PUT",
                "/loans/{{loanB1Id}}/renew",
                tests=[
                    "pm.test('Status 422', () => pm.response.to.have.status(422));",
                    "pm.test('business-rule-violation', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/business-rule-violation'));",
                ],
            ),
            req_item(
                "TC-18a: Borrow Book 2 (EJ-003) On-Time Flow",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-ontime-01")),
                body={"memberId": "{{memberActive}}", "bookId": "{{book2}}", "loanDays": 7},
                tests=[
                    "pm.test('Status 201', () => pm.response.to.have.status(201));",
                    "pm.environment.set('ontimeLoanId', pm.response.json().loanId);",
                ],
            ),
            req_item(
                "TC-18b: Return Book 2 On Time",
                "POST",
                "/loans/{{ontimeLoanId}}/return",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('RETURNED', () => pm.expect(pm.response.json().status).to.eql('RETURNED'));",
                ],
            ),
            req_item(
                "TC-18c: Verify No Extra Fine Created",
                "GET",
                "/fines",
                query=[("memberId", "{{memberActive}}")],
                prerequest=SLEEP_2S_SCRIPT,
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('Still exactly 1 fine', () => pm.expect(pm.response.json()).to.have.lengthOf(1));",
                ],
            ),
        ],
    }

    phase5 = {
        "name": "Phase 5 — F5: Fine Payment, Due Reminders & Notifications",
        "description": (
            "TC-19 đến TC-23: Thanh toán phạt mô phỏng, kích hoạt nhắc hạn due-soon & overdue qua Kafka, "
            "và kiểm tra validation 400. Lưu ý bước TC-22 yêu cầu chạy 1 lệnh SQL backdate trước khi gửi."
        ),
        "item": [
            req_item(
                "TC-19: Pay Fine (200 PAID)",
                "POST",
                "/fines/{{fineId}}/pay",
                headers=[header("X-Correlation-Id", "trace-e2e-pay-01")],
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('Echo X-Correlation-Id', () => pm.expect(pm.response.headers.get('X-Correlation-Id')).to.eql('trace-e2e-pay-01'));",
                    "const body = pm.response.json();",
                    "pm.test('PAID with paidAt', () => {",
                    "  pm.expect(body.status).to.eql('PAID');",
                    "  pm.expect(body.paidAt).to.be.a('string').and.not.empty;",
                    "});",
                ],
            ),
            req_item(
                "TC-20a: Pay Same Fine Again (409)",
                "POST",
                "/fines/{{fineId}}/pay",
                tests=[
                    "pm.test('Status 409', () => pm.response.to.have.status(409));",
                    "pm.test('state-conflict', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/state-conflict'));",
                ],
            ),
            req_item(
                "TC-20b: Pay Unknown Fine (404)",
                "POST",
                "/fines/99999999-9999-9999-9999-999999999999/pay",
                tests=[
                    "pm.test('Status 404', () => pm.response.to.have.status(404));",
                    "pm.test('resource-not-found', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/resource-not-found'));",
                ],
            ),
            req_item(
                "TC-21a: Borrow Book 2 (EJ-003) For Reminder",
                "POST",
                "/loans",
                headers=json_headers(header("Idempotency-Key", "e2e-reminder-01")),
                body={"memberId": "{{memberActive}}", "bookId": "{{book2}}", "loanDays": 7},
                tests=[
                    "pm.test('Status 201', () => pm.response.to.have.status(201));",
                    "pm.environment.set('reminderLoanId', pm.response.json().loanId);",
                ],
            ),
            req_item(
                "TC-21b: Trigger Due Reminders (withinDays=14)",
                "POST",
                "/loans/trigger-due-reminders",
                query=[("withinDays", "14")],
                headers=[header("X-Correlation-Id", "trace-e2e-due-soon")],
                tests=[
                    "pm.test('Status 202', () => pm.response.to.have.status(202));",
                    "const body = pm.response.json();",
                    "pm.test('4 due-soon, 0 overdue', () => {",
                    "  pm.expect(body.dueSoonPublished).to.eql(4);",
                    "  pm.expect(body.overduePublished).to.eql(0);",
                    "});",
                ],
            ),
            req_item(
                "TC-21c: Verify LOAN_DUE_SOON Notification",
                "GET",
                "/notifications",
                query=[("memberId", "{{memberActive}}")],
                prerequest=SLEEP_2S_SCRIPT,
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "const refId = pm.environment.get('reminderLoanId');",
                    "const match = body.find(n => n.type === 'LOAN_DUE_SOON' && n.correlationId === 'trace-e2e-due-soon' && n.referenceId === refId);",
                    "pm.test('LOAN_DUE_SOON recorded', () => {",
                    "  pm.expect(match).to.be.an('object');",
                    "  pm.expect(match.status).to.eql('SENT');",
                    "});",
                ],
            ),
            req_item(
                "TC-22a: Renew Overdue Loan (422) [RUN SQL BACKDATE FIRST]",
                "PUT",
                "/loans/{{reminderLoanId}}/renew",
                description=(
                    "⚠️ Trước khi chạy TC-22a/b/c, chạy lệnh SQL này trong terminal để giả lập quá hạn 2 ngày:\n\n"
                    "docker exec postgres psql -U circulation_user -d circulation_db "
                    "-c \"UPDATE loans SET due_date = NOW() - INTERVAL '2 days' WHERE id = '<reminderLoanId>';\""
                ),
                tests=[
                    "pm.test('Status 422', () => pm.response.to.have.status(422));",
                    "pm.test('business-rule-violation', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/business-rule-violation'));",
                ],
            ),
            req_item(
                "TC-22b: Trigger Overdue Reminders (default withinDays=2)",
                "POST",
                "/loans/trigger-due-reminders",
                headers=[header("X-Correlation-Id", "trace-e2e-overdue")],
                description="Chạy sau khi đã backdate due_date của {{reminderLoanId}} ở TC-22a.",
                tests=[
                    "pm.test('Status 202', () => pm.response.to.have.status(202));",
                    "const body = pm.response.json();",
                    "pm.test('1 overdue, 0 due-soon', () => {",
                    "  pm.expect(body.overduePublished).to.eql(1);",
                    "  pm.expect(body.dueSoonPublished).to.eql(0);",
                    "});",
                ],
            ),
            req_item(
                "TC-22c: Verify LOAN_OVERDUE Notification",
                "GET",
                "/notifications",
                query=[("memberId", "{{memberActive}}")],
                prerequest=SLEEP_2S_SCRIPT,
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "const body = pm.response.json();",
                    "const refId = pm.environment.get('reminderLoanId');",
                    "const match = body.find(n => n.type === 'LOAN_OVERDUE' && n.correlationId === 'trace-e2e-overdue' && n.referenceId === refId);",
                    "pm.test('LOAN_OVERDUE recorded', () => {",
                    "  pm.expect(match).to.be.an('object');",
                    "  pm.expect(match.status).to.eql('SENT');",
                    "});",
                ],
            ),
            req_item(
                "TC-23a: Trigger Reminders Invalid withinDays=-1 (400)",
                "POST",
                "/loans/trigger-due-reminders",
                query=[("withinDays", "-1")],
                tests=[
                    "pm.test('Status 400', () => pm.response.to.have.status(400));",
                    "pm.test('bad-request', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/bad-request'));",
                ],
            ),
            req_item(
                "TC-23b: Get Fines Missing memberId (400)",
                "GET",
                "/fines",
                tests=[
                    "pm.test('Status 400', () => pm.response.to.have.status(400));",
                    "pm.test('bad-request', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/bad-request'));",
                ],
            ),
            req_item(
                "TC-23c: Get Notifications Missing memberId (400)",
                "GET",
                "/notifications",
                tests=[
                    "pm.test('Status 400', () => pm.response.to.have.status(400));",
                    "pm.test('bad-request', () => pm.expect(pm.response.json().type).to.eql('https://library.local/errors/bad-request'));",
                ],
            ),
        ],
    }

    phase6 = {
        "name": "Phase 6 — Observability",
        "description": (
            "TC-24: Kiểm tra Gateway readiness. Các Prometheus counter nội bộ & Kibana/Grafana kiểm tra bằng:\n"
            "- docker exec circulation-service curl -fsS http://localhost:8083/actuator/prometheus | grep library_loans_created_total\n"
            "- docker exec circulation-service curl -fsS http://localhost:8083/actuator/prometheus | grep library_loans_returned_total\n"
            "- docker exec inventory-service curl -fsS http://localhost:8084/actuator/prometheus | grep library_inventory_reserve_conflicts_total\n"
            "- docker exec fine-service curl -fsS http://localhost:8085/actuator/prometheus | grep library_fines_calculated_total\n"
            "- Grafana: http://localhost:3000 (dashboard Library Overview)\n"
            "- Kibana: http://localhost:5601 (lọc correlationId : \"trace-e2e-return-late-01\")"
        ),
        "item": [
            req_item(
                "TC-24: Gateway Readiness Check",
                "GET",
                "/actuator/health/readiness",
                tests=[
                    "pm.test('Status 200', () => pm.response.to.have.status(200));",
                    "pm.test('UP', () => pm.expect(pm.response.json().status).to.eql('UP'));",
                ],
            ),
        ],
    }

    feature_folders = [
        folder_item(
            "01. Catalog & Inventory",
            phase1["description"],
            number_requests(phase1["item"]),
        ),
        folder_item(
            "02. Member, Borrow & Locking",
            phase2["description"],
            number_requests(phase2["item"]),
        ),
        folder_item(
            "03. Loan Renewal",
            phase3["description"],
            number_requests(phase3["item"]),
        ),
        folder_item(
            "04. Return, Fine & Notification (Kafka)",
            phase4["description"],
            number_requests(phase4["item"]),
        ),
        folder_item(
            "05. Fine Payment & Due Reminders",
            phase5["description"],
            number_requests(phase5["item"]),
        ),
        folder_item(
            "06. Observability & Health Checks",
            phase6["description"],
            number_requests(phase6["item"]),
        ),
    ]

    return {
        "info": {
            "_postman_id": new_id(),
            "name": "05_Library_Management Full E2E Test Suite",
            "description": (
                "Bộ Postman Collection v2.1 tự sinh từ tests/scenerios/e2e-all-features.md.\n"
                "Bao phủ đầy đủ 5 tính năng MVP (6 folders, 56 requests), chạy nối tiếp không xung đột state.\n\n"
                "Trước khi chạy: reset sạch dữ liệu DB (xem mục 2 trong tests/scenerios/e2e-all-features.md) "
                "và chọn Environment 'Library Management - Local'.\n"
                "Lưu ý: Trước bước Renew Overdue Loan (05 / 07.) cần chạy 1 lệnh SQL backdate due_date trong mô tả request."
            ),
            "schema": COLLECTION_SCHEMA,
        },
        "item": feature_folders,
        "variable": [],
    }


def upload_to_postman(
    endpoint: str,
    payload_key: str,
    data: dict[str, Any],
    api_key: str,
    workspace_id: str | None,
) -> dict[str, Any]:
    url = f"{POSTMAN_API_BASE}/{endpoint}"
    if workspace_id:
        url = f"{url}?workspace={workspace_id}"
    req = urllib.request.Request(
        url,
        data=json.dumps({payload_key: data}, ensure_ascii=False).encode("utf-8"),
        headers={
            "X-Api-Key": api_key,
            "Content-Type": "application/json",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"Postman API {endpoint} failed with HTTP {exc.code}: {detail}") from exc


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate Postman Collection v2.1 & Environment JSON for all 5 MVP features."
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=Path(__file__).resolve().parent,
        help="Directory to write generated JSON files (default: tests/postman/).",
    )
    parser.add_argument(
        "--upload",
        action="store_true",
        help="Upload generated collection and environment directly to Postman Cloud API.",
    )
    parser.add_argument(
        "--api-key",
        default=None,
        help="Postman API key (prefer POSTMAN_API_KEY environment variable).",
    )
    parser.add_argument(
        "--workspace-id",
        default=None,
        help="Optional Postman workspace ID for upload.",
    )
    return parser.parse_args()


def main() -> int:
    args = parse_args()
    output_dir: Path = args.output_dir
    output_dir.mkdir(parents=True, exist_ok=True)

    collection = build_collection()
    environment = build_environment()

    collection_path = output_dir / "library-management-e2e.postman_collection.json"
    env_path = output_dir / "library-management-local.postman_environment.json"

    collection_path.write_text(json.dumps(collection, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    env_path.write_text(json.dumps(environment, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(f"Generated collection:  {collection_path}")
    print(f"Generated environment: {env_path}")

    if args.upload:
        api_key = args.api_key or os.environ.get("POSTMAN_API_KEY")
        if not api_key:
            print("Error: --upload requires POSTMAN_API_KEY env var or --api-key.", file=sys.stderr)
            return 1
        col_res = upload_to_postman("collections", "collection", collection, api_key, args.workspace_id)
        env_res = upload_to_postman("environments", "environment", environment, api_key, args.workspace_id)
        col_info = col_res.get("collection", {})
        env_info = env_res.get("environment", {})
        print(f"Uploaded collection:  {col_info.get('name')} (uid={col_info.get('uid')})")
        print(f"Uploaded environment: {env_info.get('name')} (uid={env_info.get('uid')})")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
