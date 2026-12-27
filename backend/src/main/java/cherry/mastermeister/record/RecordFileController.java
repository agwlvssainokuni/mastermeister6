/*
 * Copyright 2026 agwlvssainokuni
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package cherry.mastermeister.record;

import cherry.mastermeister.auth.LoginUser;
import cherry.mastermeister.common.csv.Spool;
import cherry.mastermeister.record.RecordExportService.ExportRequest;
import cherry.mastermeister.record.RecordImportService.Imported;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** CSV の出力と取込の API。 */
@RestController
@RequestMapping("/api/connections/{connectionId}/records")
class RecordFileController {

    private static final Logger log = LoggerFactory.getLogger(RecordFileController.class);

    private final RecordExportService exports;
    private final RecordImportService imports;

    RecordFileController(RecordExportService exports, RecordImportService imports) {
        this.exports = exports;
        this.imports = imports;
    }

    @PostMapping("/export")
    void export(
            @PathVariable long connectionId,
            @RequestBody ExportRequest body,
            @AuthenticationPrincipal LoginUser user,
            HttpServletResponse response)
            throws IOException {
        try (Spool spool = exports.export(user.id(), connectionId, body)) {
            response.setContentType("text/csv;charset=UTF-8");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"records.csv\"");
            response.setContentLengthLong(spool.size());
            send(spool, response);
        }
    }

    private static void send(Spool spool, HttpServletResponse response) {
        try {
            spool.copyTo(response.getOutputStream());
        } catch (IOException e) {
            // 受け取る側が、途中でやめた。応答は始まっているので、エラー応答には変えられない
            log.info("CSV を送り終える前に、接続が切れました");
        }
    }

    /** スキーマとテーブルの名前は、ファイルと同じ本文（multipart）で受け取る。 */
    @PostMapping("/import")
    Imported importCsv(
            @PathVariable long connectionId,
            @RequestParam MultipartFile file,
            @RequestParam String schema,
            @RequestParam String table,
            @RequestParam String definitionVersion,
            @AuthenticationPrincipal LoginUser user)
            throws IOException {
        return imports.read(user.id(), connectionId, schema, table, definitionVersion, file.getBytes());
    }
}
