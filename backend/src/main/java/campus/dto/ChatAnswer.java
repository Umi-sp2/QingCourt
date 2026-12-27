package campus.dto;

import campus.agent.TurnTrace;

public record ChatAnswer(String text, String source, BookingCard card, TurnTrace.Report trace) {
}
