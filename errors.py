"""
Friendly error responses for the web pages and the JSON API.

Web routes get a small HTML page; anything under ``/api/`` gets JSON. The body wording is a
fixed sentence per status code, so nothing derived from an exception can reach the client:
no stack traces, file paths, SQL or raw exception text. Unexpected errors are logged on the
server with their traceback, where they can be diagnosed, and the client is told only that
something went wrong and has been logged.

Status codes are preserved: the handler returns the same code the client would have seen.
"""
from flask import jsonify, render_template, request

from web import app

# (heading, message) per status code. Fixed text only -- never formatted with an exception.
ERRORS = {
    403: ("Not allowed", "You do not have permission to do that."),
    404: ("Page not found", "We could not find that page. It may have been moved or removed."),
    405: ("Method not allowed", "That action is not allowed on this address."),
    413: ("Upload too large", "That file is too large to send. Try a smaller one."),
    500: ("Something went wrong", "Something went wrong on our side. The problem has been logged, "
                                  "so please try again in a moment."),
}


def _is_api_request():
    return request.path.startswith("/api/")


def _respond(code):
    heading, message = ERRORS.get(code, ("Error", "Something went wrong."))
    if _is_api_request():
        return jsonify(ok=False, error=message), code
    return render_template("error.html", code=code, heading=heading, message=message), code


def _register(code):
    def handler(_error):
        return _respond(code)

    handler.__name__ = f"handle_{code}"
    app.register_error_handler(code, handler)


for _code in (403, 404, 405, 413):
    _register(_code)


@app.errorhandler(500)
def handle_500(error):
    # Keep the details server-side: log the original exception with its traceback, then
    # answer with the same generic sentence as every other 500.
    original = getattr(error, "original_exception", None)
    app.logger.error(
        "Unhandled error on %s %r", request.method, request.path,
        exc_info=original if original is not None else error,
    )
    return _respond(500)
