theme: /

    # Запуск: команда, с которой программа открывается на экране
    state: Start
        event!: runApp
        event!: run_app
        q!: * *start
        script:
            $response.replies = $response.replies || [];
            $response.replies.push({
                type: "raw",
                body: {
                    items: [
                        { command: { type: "smart_app_data", smart_app_data: { type: "hello" } } }
                    ]
                }
            });

    # Единый вход для всех фраз, которые Салют не распознал сам. Программа ищет команду
    # среди всех каналов и действий плеера. Если совпадения нет, она повторяет фразу через
    # sendText, добавив в AppState одноразовую отметку delegate с тем же исходным текстом.
    state: Say
        event!: noMatch
        script:
            var payload = ($request.rawRequest && $request.rawRequest.payload) || {};
            var text = (payload.message && payload.message.original_text) || $request.query || "";
            var meta = payload.meta || {};
            var currentApp = meta.current_app || {};
            var state = currentApp.state || {};
            if (typeof state === "string") {
                try { state = JSON.parse(state); } catch (e) { state = {}; }
            }
            var delegated = state.delegate || "";
            $response.replies = $response.replies || [];
            if (delegated && String(delegated).trim().toLowerCase() === text.trim().toLowerCase()) {
                $response.replies.push({
                    type: "raw",
                    messageName: "NOTHING_FOUND",
                    body: {}
                });
            } else {
                $response.replies.push({
                    type: "raw",
                    body: {
                        items: [
                            { command: { type: "smart_app_data", smart_app_data: { type: "say", say: text } } }
                        ]
                    }
                });
            }
