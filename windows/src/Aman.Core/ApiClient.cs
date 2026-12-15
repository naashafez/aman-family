using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;

namespace Aman.Core;

public sealed class ApiException(int status, string code) : Exception($"{status} {code}")
{
    public int Status { get; } = status;
    public string Code { get; } = code;
}

/// <summary>The device side of the AMAN API, as the phone uses it.</summary>
public sealed class ApiClient(Uri baseUrl, string? token = null, HttpMessageHandler? handler = null)
{
    private readonly HttpClient _http = new(handler ?? new HttpClientHandler()) { BaseAddress = baseUrl, Timeout = TimeSpan.FromSeconds(30) };
    public string? Token { get; set; } = token;

    private async Task<T?> Send<T>(HttpMethod method, string path, object? body = null, CancellationToken ct = default)
    {
        using var req = new HttpRequestMessage(method, path.TrimStart('/'));
        if (Token != null) req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", Token);
        if (body != null) req.Content = JsonContent.Create(body, body.GetType(), options: Json.Options);
        HttpResponseMessage res;
        try { res = await _http.SendAsync(req, ct); }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException) { throw new ApiException(0, "network"); }
        using (res)
        {
            if (!res.IsSuccessStatusCode)
            {
                var code = "error";
                try { code = (await res.Content.ReadFromJsonAsync<JsonElement>(ct)).GetProperty("detail").ToString(); }
                catch (Exception e) when (e is JsonException or InvalidOperationException or KeyNotFoundException or NotSupportedException) { }
                throw new ApiException((int)res.StatusCode, code);
            }
            if (res.StatusCode == HttpStatusCode.NoContent || typeof(T) == typeof(object)) return default;
            return await res.Content.ReadFromJsonAsync<T>(Json.Options, ct);
        }
    }

    public Task<PairResponse?> Pair(string code, string name, string model, string os, string appVersion, string tz) =>
        Send<PairResponse>(HttpMethod.Post, "/v1/device/pair",
            new { code, name, model, os_version = os, app_version = appVersion, timezone = tz });

    public Task<DeviceState?> State(CancellationToken ct = default) => Send<DeviceState>(HttpMethod.Get, "/v1/device/state", ct: ct);
    public Task UploadUsage(UsageUpload u) => Send<object>(HttpMethod.Put, "/v1/device/usage", u);
    public Task UploadApps(List<AppInfo> apps) => Send<object>(HttpMethod.Put, "/v1/device/apps", new { apps });
    public Task UploadHealth(DeviceHealth h) => Send<object>(HttpMethod.Put, "/v1/device/health", h);
    public Task Event(string kind, string? package = null, string detail = "") =>
        Send<object>(HttpMethod.Post, "/v1/device/events", new { kind, package, detail });
    public Task RequestUnlockCode(string reason = "") =>
        Send<object>(HttpMethod.Post, "/v1/device/requests", new { kind = "unlock_code", minutes = 15, package = (string?)null, reason });
    public Task RequestTime(int minutes, string reason = "") =>
        Send<object>(HttpMethod.Post, "/v1/device/requests", new { kind = "extra_time", minutes, package = (string?)null, reason });
    public Task<JsonElement> Unlock(string code) => Send<JsonElement>(HttpMethod.Post, "/v1/device/unlock", new { code });
    public Task Unlink() => Send<object>(HttpMethod.Post, "/v1/device/unlink");
}
