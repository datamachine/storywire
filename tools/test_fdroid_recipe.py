import unittest

from fdroid_recipe import SIGNER, verify_signer


class SigningCertificateTest(unittest.TestCase):
    def test_accepts_android_signer_labels(self):
        for label in ("Signer #1", "V3.0 Signer:", "V2 Signer #1:"):
            with self.subTest(label=label):
                verify_signer(f"{label} certificate SHA-256 digest: {SIGNER}")

    def test_rejects_missing_wrong_or_additional_certificates(self):
        valid = f"V3.0 Signer: certificate SHA-256 digest: {SIGNER}"
        other = "Signer #2 certificate SHA-256 digest: " + "0" * 64
        for report in ("", f"Signer #1 public key SHA-256 digest: {SIGNER}", other, valid + "\n" + other):
            with self.subTest(report=report), self.assertRaises(SystemExit):
                verify_signer(report)
