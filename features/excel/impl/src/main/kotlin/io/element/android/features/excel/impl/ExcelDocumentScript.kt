/*
 * Copyright (c) 2026 Poopak
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.excel.impl

import org.json.JSONObject

internal const val MAX_EXPORT_BYTES = 20 * 1024 * 1024

internal fun isSpreadsheet(data: ByteArray): Boolean =
    data.size in 4..MAX_EXPORT_BYTES && data[0] == 0x50.toByte() && data[1] == 0x4B.toByte() &&
        data[2] == 0x03.toByte() && data[3] == 0x04.toByte()

// The deployed sheet uses a query token, a React document and a form POST for XLSX export.
// An origin-scoped channel carries loading signals and bounded file bytes only.
internal fun excelDocumentScript(config: ExcelConfig): String = """
    (() => {
        if (window !== window.top || location.origin !== ${JSONObject.quote(config.origin)}) return;
        const secureHead = () => {
            if (!document.head) return false;
            const referrer = document.createElement("meta");
            referrer.name = "referrer";
            referrer.content = "no-referrer";
            document.head.prepend(referrer);
            const policy = document.createElement("meta");
            policy.httpEquiv = "Content-Security-Policy";
            policy.content = "default-src 'self' blob: data:; " +
                "script-src 'self' 'unsafe-inline' 'unsafe-eval' blob:; " +
                "style-src 'self' 'unsafe-inline'; connect-src 'self' blob: " + location.origin.replace("https:", "wss:") +
                "; frame-src 'none'; object-src 'none'; base-uri 'self'; form-action 'self'";
            document.head.prepend(policy);
            return true;
        };
        if (!secureHead()) {
            const observer = new MutationObserver(() => { if (secureHead()) observer.disconnect(); });
            observer.observe(document, {childList: true, subtree: true});
        }
        const timer = setInterval(() => {
            const root = document.getElementById("root");
            const sheetToken = localStorage.getItem("poopakSheetToken");
            const content = root?.querySelector("#poopak-spreadsheet, #passFile");
            if (sheetToken && content?.getBoundingClientRect().height > 0) {
                clearInterval(timer);
                ExcelNative.postMessage("ready");
            } else if (root?.querySelector("svg.fill-orange-400") && localStorage.getItem("poopakToken")) {
                clearInterval(timer);
                ExcelNative.postMessage(sheetToken ? "document-error" : "authentication-error");
            }
        }, 100);
        let transferring = false;
        const transfer = async (request) => {
            if (transferring) return;
            transferring = true;
            try {
                const res = await request();
                if (!res.ok) throw new Error();
                const length = Number(res.headers.get("Content-Length"));
                if (length > ${MAX_EXPORT_BYTES}) throw new Error();
                const reader = res.body.getReader();
                const chunks = [];
                let size = 0;
                while (true) {
                    const part = await reader.read();
                    if (part.done) break;
                    size += part.value.length;
                    if (size > ${MAX_EXPORT_BYTES}) { await reader.cancel(); throw new Error(); }
                    chunks.push(part.value);
                }
                const bytes = new Uint8Array(size);
                let offset = 0;
                for (const chunk of chunks) { bytes.set(chunk, offset); offset += chunk.length; }
                ExcelNative.postMessage(bytes.buffer);
            } catch (_) {
                ExcelNative.postMessage("transfer-error");
            } finally {
                transferring = false;
            }
        };
        const options = {credentials: "same-origin", redirect: "error", referrerPolicy: "no-referrer"};
        const exportPath = "/sheet/Workbooks/Export";
        const submit = HTMLFormElement.prototype.submit;
        HTMLFormElement.prototype.submit = function() {
            const target = new URL(this.action, location.href);
            if (target.origin !== location.origin || target.pathname !== exportPath || target.search ||
                this.method.toLowerCase() !== "post") return submit.call(this);
            const data = new URLSearchParams(new FormData(this));
            if ((data.get("saveType") || "").toLowerCase() !== "xlsx") {
                ExcelNative.postMessage("transfer-error");
                return;
            }
            transfer(() => fetch(target.href, {...options, method: "POST", body: data}));
        };
        document.addEventListener("click", (event) => {
            const link = event.target.closest?.("a[download]");
            if (!link) return;
            const target = new URL(link.href, location.href);
            if (link.href.startsWith("blob:" + location.origin + "/")) {
                event.preventDefault();
                transfer(() => fetch(link.href));
            } else if (target.origin === location.origin && target.pathname.startsWith("/sheet/") && !target.search && !target.hash) {
                event.preventDefault();
                transfer(() => fetch(target.href, options));
            }
        }, true);
        Object.defineProperty(window, "ExcelDownload", {value: (url) => {
            const target = new URL(url, location.href);
            if (target.origin === location.origin && target.pathname.startsWith("/sheet/") && !target.search && !target.hash) {
                transfer(() => fetch(target.href, options));
            }
        }});
    })();
""".trimIndent()
