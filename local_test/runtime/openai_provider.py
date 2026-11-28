"""Organizer-owned, generation-capped Chat Completions transport.

The configured upstream must actually enforce its configured generation cap
(``max_completion_tokens`` for OpenAI, ``max_tokens`` for DeepSeek), including
reasoning tokens. Local accounting verifies its report;
it cannot prove a dishonest upstream's generation behavior. There is no retry,
CLI fallback, remote proxy support, tool use, or participant-controlled request options.
"""
from __future__ import annotations

import copy
import http.client
import ipaddress
import json
import math
import queue
import socket
import ssl
import threading
import time
from urllib.parse import urlsplit


class ProviderError(RuntimeError):
    """Safe error code only: never contains upstream output or credentials."""

    def __init__(self, code: str):
        self.code = code
        super().__init__(code)


class _Deadline:
    def __init__(self, seconds):
        self.end = time.monotonic() + seconds
        self.lock = threading.Lock()
        self.cancelled = False
        self.sock = None

    def remaining(self):
        remaining = self.end - time.monotonic()
        if self.cancelled or remaining <= 0:
            raise ProviderError("PROVIDER_TIMEOUT")
        return remaining

    def attach(self, sock):
        with self.lock:
            if self.cancelled or time.monotonic() >= self.end:
                sock.close()
                raise ProviderError("PROVIDER_TIMEOUT")
            self.sock = sock
            sock.settimeout(self.remaining())

    def cancel(self):
        with self.lock:
            self.cancelled = True
            if self.sock is not None:
                try:
                    self.sock.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass
                self.sock.close()


class _Connection(http.client.HTTPConnection):
    """Direct connection with cancellable sockets and a shared absolute deadline."""

    def __init__(self, host, port, deadline, tls):
        super().__init__(host, port, timeout=deadline.remaining())
        self.deadline = deadline
        self.tls = tls

    def connect(self):
        # DNS itself is not cancellable in stdlib. It runs in the daemon worker;
        # the caller still returns at its deadline, and cancellation is checked
        # before any socket is opened after DNS completes.
        addresses = socket.getaddrinfo(self.host, self.port, type=socket.SOCK_STREAM)
        last_error = None
        for family, kind, proto, _, address in addresses:
            self.deadline.remaining()
            sock = socket.socket(family, kind, proto)
            try:
                self.deadline.attach(sock)
                sock.connect(address)
                self.deadline.remaining()
                if self.tls:
                    sock = ssl.create_default_context().wrap_socket(
                        sock, server_hostname=self.host, do_handshake_on_connect=False
                    )
                    self.deadline.attach(sock)
                    sock.do_handshake()
                self.deadline.remaining()
                self.sock = sock
                return
            except OSError as exc:
                sock.close()
                last_error = exc
        if last_error is not None:
            raise last_error
        raise ProviderError("PROVIDER_CONNECTION_ERROR")


class _ProxyConnection(_Connection):
    """CONNECT through an organizer-owned loopback proxy, then verify TLS to the target."""
    def __init__(self, proxy_host, proxy_port, host, port, deadline):
        super().__init__(proxy_host, proxy_port, deadline, tls=False)
        self.set_tunnel(host, port)

    def connect(self):
        super().connect()
        self.deadline.remaining()
        self._tunnel()
        self.deadline.remaining()
        sock = ssl.create_default_context().wrap_socket(
            self.sock, server_hostname=self._tunnel_host, do_handshake_on_connect=False
        )
        self.deadline.attach(sock)
        sock.do_handshake()
        self.deadline.remaining()
        self.sock = sock


def _integer(value):
    return type(value) is int and value >= 0


def _unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate JSON key")
        result[key] = value
    return result


class OpenAIProvider:
    """Fixed organizer configuration; ``complete`` accepts no request overrides.

    ``base_url`` is an API root such as ``https://api.openai.com/v1`` or the
    complete Chat Completions endpoint. HTTP is permitted only on loopback for
    local testing. ``returned_models`` explicitly permits upstream alias IDs.
    Set ``require_reasoning_tokens=False`` only for a known non-reasoning model.
    """

    real_model = True

    def __init__(self, base_url, api_key, model, *, reasoning_effort="medium",
                 dialect="openai",
                 returned_models=None, require_reasoning_tokens=True,
                 proxy_url=None, stream_upstream=None,
                 max_request_bytes=2 * 1024 * 1024,
                 max_response_bytes=2 * 1024 * 1024):
        try:
            parsed = urlsplit(base_url)
            port = parsed.port
            host = parsed.hostname
            if (parsed.scheme not in {"https", "http"} or not host
                    or parsed.username is not None or parsed.password is not None
                    or parsed.query or parsed.fragment):
                raise ValueError()
            if parsed.scheme == "http":
                try:
                    loopback = ipaddress.ip_address(host).is_loopback
                except ValueError:
                    loopback = host.lower() == "localhost"
                if not loopback:
                    raise ValueError()
            if not isinstance(api_key, str) or not api_key or any(c in api_key for c in "\r\n"):
                raise ValueError()
            if not isinstance(model, str) or not model.strip():
                raise ValueError()
            if dialect not in {"openai", "deepseek"}:
                raise ValueError()
            efforts = ({None, "low", "medium", "high", "max"} if dialect == "deepseek"
                       else {None, "none", "minimal", "low", "medium", "high", "xhigh"})
            if reasoning_effort not in efforts:
                raise ValueError()
            if type(require_reasoning_tokens) is not bool:
                raise ValueError()
            if stream_upstream is not None and type(stream_upstream) is not bool:
                raise ValueError()
            proxy = None
            if proxy_url is not None:
                proxy = urlsplit(proxy_url)
                proxy_host = proxy.hostname
                proxy_port = proxy.port
                if (parsed.scheme != 'https' or proxy.scheme != 'http' or not proxy_host
                        or not proxy_port or proxy.username is not None or proxy.password is not None
                        or proxy.path not in ('', '/') or proxy.query or proxy.fragment):
                    raise ValueError()
                try:
                    proxy_loopback = ipaddress.ip_address(proxy_host).is_loopback
                except ValueError:
                    proxy_loopback = proxy_host.lower() == 'localhost'
                if not proxy_loopback:
                    raise ValueError()
            if any(type(v) is not int or v < 1 for v in (max_request_bytes, max_response_bytes)):
                raise ValueError()
            if returned_models is not None and (not isinstance(returned_models, (list, tuple, set, frozenset))
                    or any(not isinstance(v, str) or not v.strip() for v in returned_models)):
                raise ValueError()
        except (TypeError, ValueError, AttributeError):
            raise ProviderError("INVALID_PROVIDER_CONFIG") from None
        self._host, self._port = host, port or (443 if parsed.scheme == "https" else 80)
        self._tls = parsed.scheme == "https"
        path = parsed.path.rstrip("/")
        self._path = path if path.endswith("/chat/completions") else path + "/chat/completions"
        self._api_key = api_key
        self.model = model
        self.dialect = dialect
        self.reasoning_effort = "high" if dialect == "deepseek" and reasoning_effort == "medium" else reasoning_effort
        self.returned_models = frozenset([model, *(returned_models or [])])
        self.require_reasoning_tokens = require_reasoning_tokens
        self._proxy = (proxy.hostname, proxy.port) if proxy is not None else None
        self.stream_upstream = (dialect == 'deepseek') if stream_upstream is None else stream_upstream
        self.max_request_bytes = max_request_bytes
        self.max_response_bytes = max_response_bytes

    def complete(self, messages, token_limit, seconds):
        if (type(token_limit) is not int or token_limit < 1
                or type(seconds) not in (int, float) or not math.isfinite(seconds) or seconds <= 0):
            raise ProviderError("INVALID_PROVIDER_REQUEST")
        deadline = _Deadline(seconds)
        self._validate_messages(messages)
        cap_field = "max_tokens" if self.dialect == "deepseek" else "max_completion_tokens"
        streaming = self.stream_upstream
        payload = {"model": self.model, "messages": messages, "n": 1, "stream": streaming,
                   cap_field: token_limit}
        if streaming:
            payload["stream_options"] = {"include_usage": True}
        if self.dialect == "openai":
            payload["store"] = False
        if self.reasoning_effort is not None:
            payload["reasoning_effort"] = self.reasoning_effort
        try:
            body = json.dumps(payload, ensure_ascii=False, allow_nan=False).encode("utf-8")
        except (TypeError, ValueError, UnicodeError):
            raise ProviderError("INVALID_PROVIDER_REQUEST") from None
        if len(body) > self.max_request_bytes:
            raise ProviderError("PROVIDER_REQUEST_TOO_LARGE")
        result = queue.Queue(maxsize=1)

        def request():
            try:
                response = self._request(body, deadline, streaming=streaming)
                result.put(self._validate_response(response, token_limit))
            except ProviderError as exc:
                result.put(exc)
            except (TimeoutError, socket.timeout):
                result.put(ProviderError("PROVIDER_TIMEOUT"))
            except Exception:
                # Exception messages from parsers/HTTP libraries can include
                # arbitrary provider-controlled bytes. Never expose them.
                result.put(ProviderError("PROVIDER_PROTOCOL_ERROR"))

        worker = threading.Thread(target=request, daemon=True, name="organizer-provider")
        try:
            deadline.remaining()
            worker.start()
            try:
                response = result.get(timeout=deadline.remaining())
            except queue.Empty:
                raise ProviderError("PROVIDER_TIMEOUT") from None
            deadline.remaining()
            if isinstance(response, ProviderError):
                raise response from None
            return response
        finally:
            deadline.cancel()

    @staticmethod
    def _validate_messages(messages):
        if not isinstance(messages, list) or not messages:
            raise ProviderError("INVALID_PROVIDER_REQUEST")
        for message in messages:
            if (not isinstance(message, dict) or set(message) != {"role", "content"}
                    or not isinstance(message["role"], str)
                    or message["role"] not in {"system", "developer", "user", "assistant"}):
                raise ProviderError("INVALID_PROVIDER_REQUEST")
            content = message["content"]
            if isinstance(content, str):
                continue
            if not isinstance(content, list) or not content:
                raise ProviderError("INVALID_PROVIDER_REQUEST")
            for part in content:
                if not isinstance(part, dict):
                    raise ProviderError("INVALID_PROVIDER_REQUEST")
                if part.get("type") == "text" and set(part) == {"type", "text"} and isinstance(part["text"], str):
                    continue
                if part.get("type") == "image_url" and set(part) == {"type", "image_url"}:
                    image = part["image_url"]
                    if (isinstance(image, dict) and set(image) <= {"url", "detail"}
                            and isinstance(image.get("url"), str)
                            and image["url"].startswith("data:image/")
                            and isinstance(image.get("detail", "auto"), str)
                            and image.get("detail", "auto") in {"auto", "low", "high"}):
                        continue
                raise ProviderError("INVALID_PROVIDER_REQUEST")

    def _request(self, body, deadline, *, streaming=False):
        connection = (_ProxyConnection(*self._proxy, self._host, self._port, deadline)
                      if self._proxy else _Connection(self._host, self._port, deadline, self._tls))
        try:
            connection.request("POST", self._path, body=body,
                               headers={"Authorization": "Bearer " + self._api_key,
                                        "Content-Type": "application/json", "Accept": "text/event-stream" if streaming else "application/json"})
            deadline.remaining()
            response = connection.getresponse()
            deadline.remaining()
            if response.status != 200:
                raise ProviderError("PROVIDER_HTTP_" + str(response.status))
            if streaming:
                if response.getheader("Content-Type", "").split(";", 1)[0].strip().lower() != "text/event-stream":
                    raise ProviderError("PROVIDER_PROTOCOL_ERROR")
                return self._read_stream(response, deadline)
            length = response.getheader("Content-Length")
            if length is not None:
                try:
                    size = int(length)
                except ValueError:
                    raise ProviderError("PROVIDER_PROTOCOL_ERROR") from None
                if size < 0:
                    raise ProviderError("PROVIDER_PROTOCOL_ERROR")
                if size > self.max_response_bytes:
                    raise ProviderError("PROVIDER_RESPONSE_TOO_LARGE")
            data = bytearray()
            while True:
                deadline.remaining()
                part = response.read1(min(16384, self.max_response_bytes + 1 - len(data)))
                deadline.remaining()
                if not part:
                    break
                data.extend(part)
                if len(data) > self.max_response_bytes:
                    raise ProviderError("PROVIDER_RESPONSE_TOO_LARGE")
            if length is not None and len(data) != size:
                raise ProviderError("PROVIDER_PROTOCOL_ERROR")
            try:
                return json.loads(data, object_pairs_hook=_unique_object,
                                  parse_constant=lambda _: (_ for _ in ()).throw(ValueError()))
            except (ValueError, UnicodeError):
                raise ProviderError("PROVIDER_INVALID_JSON") from None
        finally:
            connection.close()

    def _read_stream(self, response, deadline):
        """Collect bounded SSE deltas privately and require final usage and DONE."""
        pending = bytearray()
        event_data = []
        total_bytes = 0
        parts, reasoning_parts = [], []
        identity = None
        model = None
        created = None
        finish = None
        usage = None
        done = False

        def consume_event():
            nonlocal identity, model, created, finish, usage, done
            if not event_data:
                return
            raw = b'\n'.join(event_data)
            event_data.clear()
            if raw == b'[DONE]':
                if done:
                    raise ProviderError('PROVIDER_PROTOCOL_ERROR')
                done = True
                return
            if done:
                raise ProviderError('PROVIDER_PROTOCOL_ERROR')
            try:
                item = json.loads(raw, object_pairs_hook=_unique_object,
                                  parse_constant=lambda _: (_ for _ in ()).throw(ValueError()))
            except (ValueError, UnicodeError):
                raise ProviderError('PROVIDER_INVALID_JSON') from None
            if not isinstance(item, dict) or item.get('object') != 'chat.completion.chunk':
                raise ProviderError('PROVIDER_PROTOCOL_ERROR')
            item_id, item_model, item_created = item.get('id'), item.get('model'), item.get('created')
            if not isinstance(item_id, str) or not isinstance(item_model, str) or not _integer(item_created):
                raise ProviderError('PROVIDER_PROTOCOL_ERROR')
            if identity is None:
                identity, model, created = item_id, item_model, item_created
            elif (item_id, item_model, item_created) != (identity, model, created):
                raise ProviderError('PROVIDER_PROTOCOL_ERROR')
            choices = item.get('choices')
            if choices == [] and self.dialect == 'openai':
                if finish is None or usage is not None or not isinstance(item.get('usage'), dict):
                    raise ProviderError('INVALID_USAGE')
                usage = item['usage']
                return
            if not isinstance(choices, list) or len(choices) != 1 or not isinstance(choices[0], dict):
                raise ProviderError('INVALID_PROVIDER_CHOICES')
            choice = choices[0]
            delta = choice.get('delta')
            if (type(choice.get('index')) is not int or choice['index'] != 0
                    or not isinstance(delta, dict) or finish is not None
                    or set(delta) - {'role', 'content', 'reasoning_content', 'tool_calls', 'function_call', 'audio', 'refusal'}
                    or delta.get('role') not in (None, 'assistant')
                    or any(delta.get(key) is not None for key in ('tool_calls', 'function_call', 'audio', 'refusal'))):
                raise ProviderError('INVALID_PROVIDER_MESSAGE')
            for field, dest in (('content', parts), ('reasoning_content', reasoning_parts)):
                value = delta.get(field)
                if value is not None:
                    if not isinstance(value, str):
                        raise ProviderError('INVALID_PROVIDER_MESSAGE')
                    dest.append(value)
            reason = choice.get('finish_reason')
            if reason is not None:
                if reason not in {'stop', 'length'}:
                    raise ProviderError('INVALID_PROVIDER_MESSAGE')
                finish = reason
            if item.get('usage') is not None:
                if usage is not None or reason is None or not isinstance(item['usage'], dict):
                    raise ProviderError('INVALID_USAGE')
                usage = item['usage']

        while not done:
            deadline.remaining()
            data = response.read1(min(16384, self.max_response_bytes + 1 - total_bytes))
            deadline.remaining()
            if not data:
                break
            total_bytes += len(data)
            if total_bytes > self.max_response_bytes:
                raise ProviderError('PROVIDER_RESPONSE_TOO_LARGE')
            pending.extend(data)
            while b'\n' in pending:
                line, _, rest = pending.partition(b'\n')
                pending = bytearray(rest)
                line = line.rstrip(b'\r')
                if not line:
                    consume_event()
                elif line.startswith(b':'):
                    continue
                elif line.startswith(b'data:'):
                    value = line[5:]
                    event_data.append(value[1:] if value.startswith(b' ') else value)
                else:
                    raise ProviderError('PROVIDER_PROTOCOL_ERROR')
        if not done or finish is None or usage is None or identity is None:
            raise ProviderError('PROVIDER_INCOMPLETE_STREAM')
        message = {'role': 'assistant', 'content': ''.join(parts)}
        if reasoning_parts:
            message['reasoning_content'] = ''.join(reasoning_parts)
        return {'id': identity, 'object': 'chat.completion', 'created': created, 'model': model,
                'choices': [{'index': 0, 'finish_reason': finish, 'message': message}], 'usage': usage}

    def _validate_response(self, response, limit):
        if not isinstance(response, dict):
            raise ProviderError("PROVIDER_PROTOCOL_ERROR")
        if not isinstance(response.get("model"), str) or response["model"] not in self.returned_models:
            raise ProviderError("UNEXPECTED_MODEL_ID")
        usage = response.get("usage")
        if not isinstance(usage, dict):
            raise ProviderError("MISSING_USAGE")
        counts = [usage.get(key) for key in ("prompt_tokens", "completion_tokens", "total_tokens")]
        if not all(_integer(value) for value in counts):
            raise ProviderError("INVALID_USAGE")
        prompt, completion, total = counts
        if total != prompt + completion or completion > limit:
            raise ProviderError("TOKEN_LIMIT_OR_USAGE_MISMATCH")
        details = usage.get("completion_tokens_details")
        if details is not None and not isinstance(details, dict):
            raise ProviderError("UNMETERED_REASONING")
        reasoning = details.get("reasoning_tokens") if isinstance(details, dict) else None
        if ((self.require_reasoning_tokens or reasoning is not None)
                and (not _integer(reasoning) or reasoning > completion)):
            raise ProviderError("UNMETERED_REASONING")
        choices = response.get("choices")
        if not isinstance(choices, list) or len(choices) != 1 or not isinstance(choices[0], dict):
            raise ProviderError("INVALID_PROVIDER_CHOICES")
        choice = choices[0]
        message = choice.get("message")
        if (type(choice.get("index")) is not int or choice["index"] != 0
                or not isinstance(choice.get("finish_reason"), str)
                or choice["finish_reason"] not in {"stop", "length"}
                or not isinstance(message, dict) or message.get("role") != "assistant"
                or not isinstance(message.get("content"), str)
                or any(message.get(key) is not None for key in ("tool_calls", "function_call", "audio", "refusal"))):
            raise ProviderError("INVALID_PROVIDER_MESSAGE")
        if response.get("object") != "chat.completion":
            raise ProviderError("PROVIDER_PROTOCOL_ERROR")
        # Expose only the normal, validated text completion envelope. Extra
        # provider fields cannot become another unvalidated output channel.
        normalized = {"object": "chat.completion", "model": response["model"],
                      "choices": [{"index": 0, "finish_reason": choice["finish_reason"],
                                   "message": {"role": "assistant", "content": message["content"]}}],
                      "usage": {"prompt_tokens": prompt, "completion_tokens": completion,
                                "total_tokens": total}}
        if reasoning is not None:
            normalized["usage"]["completion_tokens_details"] = {"reasoning_tokens": reasoning}
        # DeepSeek exposes reasoning separately from the final answer. Preserve
        # it only in this organizer-private envelope, after cap verification.
        # Callers must forward only message.content to participant clients.
        if self.dialect == "deepseek" and message.get("reasoning_content") is not None:
            if not isinstance(message["reasoning_content"], str):
                raise ProviderError("INVALID_PROVIDER_MESSAGE")
            normalized["choices"][0]["message"]["reasoning_content"] = message["reasoning_content"]
        for key in ("id", "created"):
            if key in response:
                value = response[key]
                if (key == "id" and not isinstance(value, str)) or (key == "created" and not _integer(value)):
                    raise ProviderError("PROVIDER_PROTOCOL_ERROR")
                normalized[key] = value
        return copy.deepcopy(normalized)
