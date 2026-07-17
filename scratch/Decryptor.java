package scratch;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.security.Key;
import java.util.Base64;

public class Decryptor {
    private static final byte[] KEY_VAL = new byte[] {
        'S', 'y', 'n', 'i', 't', 'i', 'V', 'e', 'r', 'i', 'f', 'y', 'K', 'e', 'y', '1'
    };

    public static void main(String[] args) throws Exception {
        String encryptedStr = "DqqmzLdJKXFSQzkv5gxtng==";
        Cipher cipher = Cipher.getInstance("AES");
        Key key = new SecretKeySpec(KEY_VAL, "AES");
        cipher.init(Cipher.DECRYPT_MODE, key);
        byte[] decryptedBytes = cipher.doFinal(Base64.getDecoder().decode(encryptedStr));
        String result = new String(decryptedBytes, "UTF-8");
        System.out.println("Decrypted Value: " + result);
    }
}
