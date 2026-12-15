using System.Security.Cryptography;

namespace Aman.Core;

/// <summary>Checks the parent PIN offline against the server's "pbkdf2_sha256$iter$salt$hash".</summary>
public static class Pin
{
    public static bool Verify(string? stored, string pin)
    {
        if (string.IsNullOrWhiteSpace(stored) || pin.Length == 0) return false;
        var parts = stored.Split('$');
        if (parts.Length != 4 || parts[0] != "pbkdf2_sha256") return false;
        if (!int.TryParse(parts[1], out var iter) || iter < 1_000 || iter > 2_000_000) return false;
        try
        {
            var salt = Convert.FromHexString(parts[2]);
            var expected = Convert.FromHexString(parts[3]);
            var actual = Rfc2898DeriveBytes.Pbkdf2(pin, salt, iter, HashAlgorithmName.SHA256, expected.Length);
            return CryptographicOperations.FixedTimeEquals(actual, expected);
        }
        catch (FormatException) { return false; }
    }
}
