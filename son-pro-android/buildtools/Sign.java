import com.android.apksig.ApkSigner;
import java.io.*; import java.security.*; import java.security.cert.X509Certificate; import java.util.*;
public class Sign { public static void main(String[] a) throws Exception {
  KeyStore ks = KeyStore.getInstance("PKCS12"); char[] pw = a[1].toCharArray();
  try (FileInputStream f = new FileInputStream(a[0])) { ks.load(f, pw); }
  PrivateKey k = (PrivateKey) ks.getKey("sonpro", pw);
  X509Certificate c = (X509Certificate) ks.getCertificate("sonpro");
  ApkSigner.SignerConfig sc = new ApkSigner.SignerConfig.Builder("sonpro", k, Collections.singletonList(c)).build();
  new ApkSigner.Builder(Collections.singletonList(sc)).setInputApk(new File(a[2])).setOutputApk(new File(a[3]))
    .setMinSdkVersion(33).setV1SigningEnabled(false).setV2SigningEnabled(true).build().sign();
}}
