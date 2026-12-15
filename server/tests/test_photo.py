"""The child's profile photo: set by a parent, seen only inside the family."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture
from test_chat import files  # noqa: F401

JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 200
PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 200


def test_child_photo(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    assert client.get(f"/v1/children/{cid}", headers=H(tok)).json()["photo"] == 0
    assert client.get(f"/v1/children/{cid}/photo", headers=H(tok)).status_code == 404

    # only real pictures, and not too big
    r = client.put(f"/v1/children/{cid}/photo", content=b"<html>", headers=H(tok))
    assert r.status_code == 422
    r = client.put(f"/v1/children/{cid}/photo", content=JPEG + b"\x00" * (2 * 1024 * 1024), headers=H(tok))
    assert r.status_code == 413
    # the child cannot change it
    assert client.put(f"/v1/children/{cid}/photo", content=JPEG, headers=H(dtok)).status_code in (401, 403)

    r = client.put(f"/v1/children/{cid}/photo", content=JPEG, headers=H(tok))
    assert r.status_code == 200 and r.json()["photo"] == 1
    got = client.get(f"/v1/children/{cid}/photo", headers=H(tok))
    assert got.status_code == 200 and got.content == JPEG and got.headers["content-type"] == "image/jpeg"
    # the child's own phone sees it too
    assert client.get(f"/v1/children/{cid}/photo", headers=H(dtok)).content == JPEG

    r = client.put(f"/v1/children/{cid}/photo", content=PNG, headers=H(tok))
    assert r.json()["photo"] == 2
    assert client.get(f"/v1/children/{cid}/photo", headers=H(tok)).headers["content-type"] == "image/png"

    # another family cannot see or change it
    other = register(client, email="other@example.com")
    assert client.get(f"/v1/children/{cid}/photo", headers=H(other)).status_code == 404
    assert client.put(f"/v1/children/{cid}/photo", content=JPEG, headers=H(other)).status_code == 404

    assert client.delete(f"/v1/children/{cid}/photo", headers=H(tok)).json()["photo"] == 0
    assert client.get(f"/v1/children/{cid}/photo", headers=H(tok)).status_code == 404
