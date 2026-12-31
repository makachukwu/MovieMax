import SwiftUI

struct AiView: View {
    @EnvironmentObject private var appState: AppState
    @State private var message = ""
    @State private var reply: String?
    @State private var recommendations: [AiRecommendation] = []
    @State private var loading = false
    @State private var error: String?

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("Tell MovieMax what you're in the mood for — comedy, horror, a series, or something like a title you love.")
                        .foregroundStyle(MovieMaxTheme.grayText)
                        .fixedSize(horizontal: false, vertical: true)
                        .font(.subheadline)

                    if loading {
                        VStack(alignment: .leading, spacing: 10) {
                            ShimmerBlock(cornerRadius: 4).frame(height: 14)
                            ShimmerBlock(cornerRadius: 4).frame(width: 220, height: 12)
                            ShimmerBlock(cornerRadius: 4).frame(width: 160, height: 12)
                            PosterGridShimmer(columns: 3, count: 3)
                        }
                        .padding(.top, 8)
                    }
                    if let error {
                        Text(error).foregroundStyle(.red)
                    }
                    if let reply, !reply.isEmpty {
                        Text(reply)
                            .foregroundStyle(.white)
                            .padding()
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(MovieMaxTheme.surface)
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                    }
                    ForEach(recommendations) { rec in
                        Button {
                            appState.path.append(.search(query: rec.title))
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(rec.title).bold().foregroundStyle(MovieMaxTheme.cyan)
                                Text(rec.reason).font(.caption).foregroundStyle(MovieMaxTheme.grayText)
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding()
                            .background(MovieMaxTheme.surface)
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                    }
                }
                .padding()
            }

            HStack(spacing: 10) {
                TextField("What are you in the mood for?", text: $message)
                    .padding(12)
                    .background(MovieMaxTheme.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    .foregroundStyle(.white)
                Button {
                    Task { await send() }
                } label: {
                    Image(systemName: "paperplane.fill")
                        .foregroundStyle(.black)
                        .padding(12)
                        .background(MovieMaxTheme.cyan)
                        .clipShape(Circle())
                }
                .disabled(loading || message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding()
            .background(MovieMaxTheme.background)
        }
        .background(MovieMaxTheme.background.ignoresSafeArea())
        .navigationTitle("AI")
    }

    private func send() async {
        let trimmed = message.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        message = ""
        loading = true
        error = nil
        reply = nil
        recommendations = []
        do {
            let result = try await AiRepository().chat(message: trimmed)
            reply = result.reply
            recommendations = result.recommendations
        } catch {
            self.error = error.localizedDescription
        }
        loading = false
    }
}
