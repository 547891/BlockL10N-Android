"""Android 启动入口：在应用进程内跑起译方块的本地服务。

真机上踩过的坑，这里逐条兜住：

1. 服务必须是进程级单例。Activity 重建、用户点「重新启动」，都会再次调用 start()。
   如果每次都 new 一个 uvicorn，第二个实例会在 bind 时抛
   `OSError: [Errno 98] address already in use`，整个启动页就变成报错页。
2. 端口不能写死。8765 可能被上次没退干净的实例、或手机上别的程序占着。
   先探测 8765 上是不是「本应用的服务」，是就直接复用；不是就顺延换端口，
   并把最终端口返回给 Java 侧，由它拼 URL。
3. 先自己 bind 再交给 uvicorn（run(sockets=...)），避免「探测端口空闲 → uvicorn 去 bind」
   之间被别的进程抢走，从根上消掉 TOCTOU 竞态。
4. uvicorn 启动失败时会 sys.exit(1)。在子线程里它只结束该线程，但会把 SystemExit
   抛给 Java 侧，所以这里显式吞掉并转成可读错误。
"""

import os
import socket
import sys
import threading
import time
import traceback
import urllib.request

# 8765 被占时最多往后顺延这么多个端口
PORT_SPAN = 24

_lock = threading.RLock()
_state = {
    "port": 0,       # 已经在服务的端口，0 表示还没起来
    "server": None,  # uvicorn.Server 实例
    "thread": None,  # 跑 uvicorn 的线程
    "error": None,   # 启动失败时的堆栈
}


def _is_ours(port, timeout=0.8):
    """端口上跑的是不是译方块自己的服务。"""
    if not port:
        return False
    try:
        url = "http://127.0.0.1:%d/api/meta" % int(port)
        with urllib.request.urlopen(url, timeout=timeout) as resp:
            if getattr(resp, "status", 200) != 200:
                return False
            raw = resp.read(4096).decode("utf-8", "ignore")
    except Exception:
        return False
    low = raw.lower()
    return "blockl10n" in low or "译方块" in raw


def _bind(port):
    """尝试独占绑定一个本地端口，成功返回 socket，失败返回 None。"""
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        # 允许复用 TIME_WAIT 状态的端口：上次崩溃后立刻重开不会卡住
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.bind(("127.0.0.1", int(port)))
        sock.listen(256)
        return sock
    except OSError:
        try:
            sock.close()
        except Exception:
            pass
        return None


def _serve(sock, port):
    """在独立线程里跑 uvicorn，接受已经 bind 好的 socket。"""
    try:
        import uvicorn
        import app as webapp

        config = uvicorn.Config(
            webapp.app,
            host="127.0.0.1",
            port=int(port),
            log_level="warning",
            access_log=False,
            loop="asyncio",
        )
        server = uvicorn.Server(config)
        # 非主线程注册信号处理器会报错，直接禁用
        try:
            server.install_signal_handlers = lambda: None
        except Exception:
            pass
        _state["server"] = server
        server.run(sockets=[sock])
    except SystemExit:
        # uvicorn 绑定/启动失败时会 sys.exit(1)，这里不能让它冒到 Java 侧
        pass
    except BaseException:
        _state["error"] = traceback.format_exc()


def _prepare_env(app_root, data_root, cache_dir):
    app_root = str(app_root)
    data_root = str(data_root)
    cache_dir = str(cache_dir)

    os.environ["BLOCKL10N_DATA"] = data_root
    os.environ["TMPDIR"] = cache_dir
    os.environ["TEMP"] = cache_dir
    os.environ["TMP"] = cache_dir
    os.makedirs(data_root, exist_ok=True)
    os.makedirs(cache_dir, exist_ok=True)

    if app_root not in sys.path:
        sys.path.insert(0, app_root)
    try:
        os.chdir(app_root)
    except OSError:
        pass


def start(app_root, data_root, cache_dir, port=8765):
    """启动本地服务，阻塞到可用为止，返回实际监听的端口。

    重复调用是安全的：已经在跑就直接返回同一个端口。
    """
    try:
        return _start(app_root, data_root, cache_dir, port)
    except BaseException:
        # 留给 Java 侧展示（启动页会优先读这个文件）
        try:
            folder = str(data_root)
            os.makedirs(folder, exist_ok=True)
            with open(os.path.join(folder, "last_error.txt"), "w", encoding="utf-8") as fh:
                fh.write(traceback.format_exc())
        except Exception:
            pass
        raise


def _start(app_root, data_root, cache_dir, port=8765):
    with _lock:
        _prepare_env(app_root, data_root, cache_dir)

        # 清掉上一轮的失败记录，避免 Java 侧读到过期堆栈
        try:
            os.remove(os.path.join(str(data_root), "last_error.txt"))
        except OSError:
            pass

        # 1. 本进程里已经起过，而且服务还活着 —— 直接复用
        if _state["port"] and _is_ours(_state["port"]):
            return _state["port"]

        # 2. 端口上已经有本应用的服务（比如上一轮 Activity 留下的）—— 接管复用
        try:
            preferred = int(port or 8765)
        except (TypeError, ValueError):
            preferred = 8765

        if _is_ours(preferred):
            _state["port"] = preferred
            _state["error"] = None
            return preferred

        # 3. 找一个能独占的端口
        _state["error"] = None
        sock = None
        chosen = 0
        for candidate in range(preferred, preferred + PORT_SPAN):
            sock = _bind(candidate)
            if sock is not None:
                chosen = candidate
                break
            # 端口被占，但占着它的可能正是本应用上一轮起的服务 —— 接管，不再起第二个
            if _is_ours(candidate):
                _state["port"] = candidate
                _state["error"] = None
                return candidate
        if sock is None:
            raise RuntimeError(
                "端口 %d–%d 都被占用，无法启动本地服务。\n"
                "请完全退出应用后重试。" % (preferred, preferred + PORT_SPAN - 1)
            )

        # 4. 起线程并等它就绪
        thread = threading.Thread(
            target=_serve, args=(sock, chosen), name="blockl10n-http", daemon=True
        )
        thread.start()
        _state["thread"] = thread

        deadline = time.time() + 90.0
        while time.time() < deadline:
            if _state["error"]:
                raise RuntimeError("本地服务启动失败：\n" + _state["error"])
            if not thread.is_alive() and not _is_ours(chosen):
                raise RuntimeError(
                    "本地服务意外退出。\n" + (_state["error"] or "端口 %d 已被关闭" % chosen)
                )
            if _is_ours(chosen, timeout=0.4):
                _state["port"] = chosen
                return chosen
            time.sleep(0.12)

        raise RuntimeError("本地服务启动超时（90 秒）。")


def status():
    """当前可用端口，0 表示服务没在跑。Java 侧「重新启动」前用来判断。"""
    port = _state["port"]
    return port if _is_ours(port) else 0


def stop():
    """主动停掉服务（目前只在调试 / 彻底重启时用）。"""
    with _lock:
        server = _state.get("server")
        if server is not None:
            try:
                server.should_exit = True
            except Exception:
                pass
        thread = _state.get("thread")
        if thread is not None:
            thread.join(timeout=3)
        _state["port"] = 0
        _state["server"] = None
        _state["thread"] = None
