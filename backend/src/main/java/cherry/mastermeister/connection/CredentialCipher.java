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
package cherry.mastermeister.connection;

import cherry.mastermeister.common.config.AppProperties;
import cherry.mastermeister.common.error.ApiException;
import cherry.mastermeister.common.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** 接続のパスワードの暗号化（CON-003）。保存する形は {@code v1:鍵の番号:IV:暗号文}。 */
@Component
public class CredentialCipher {

    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int IV_LENGTH = 12;

    private final AppProperties.Credential properties;
    private final SecureRandom random = new SecureRandom();

    CredentialCipher(AppProperties properties) {
        this.properties = properties.credential();
    }

    int activeKeyId() {
        return properties.activeKey();
    }

    public String encrypt(String plain) {
        int keyId = properties.activeKey();
        byte[] iv = new byte[IV_LENGTH];
        random.nextBytes(iv);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, properties.keyMap().get(keyId), iv)
                    .doFinal(plain.getBytes(StandardCharsets.UTF_8));
            Base64.Encoder base64 = Base64.getEncoder();
            return "v1:" + keyId + ":" + base64.encodeToString(iv) + ":" + base64.encodeToString(encrypted);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public String decrypt(String stored) {
        String[] parts = stored.split(":");
        byte[] key =
                parts.length == 4 && parts[0].equals("v1") ? properties.keyMap().get(keyIdOf(stored)) : null;
        if (key == null) {
            throw new ApiException(ErrorCode.CREDENTIAL_UNREADABLE);
        }
        try {
            byte[] iv = Base64.getDecoder().decode(parts[2]);
            return new String(
                    cipher(Cipher.DECRYPT_MODE, key, iv)
                            .doFinal(Base64.getDecoder().decode(parts[3])),
                    StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new ApiException(ErrorCode.CREDENTIAL_UNREADABLE, e);
        }
    }

    /** 暗号化に使った鍵の番号 */
    public int keyIdOf(String stored) {
        return Integer.parseInt(stored.split(":")[1]);
    }

    public boolean usesActiveKey(String stored) {
        return keyIdOf(stored) == properties.activeKey();
    }

    private static Cipher cipher(int mode, byte[] key, byte[] iv) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(ALGORITHM);
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        return cipher;
    }
}
