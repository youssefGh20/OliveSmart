"""
Exact PyTorch architectures reproduced from Cell 13 of
OliveSmart_Meknes_Pixels_Weather_v5.ipynb.
Module attribute names must match the saved .pt state_dict keys verbatim.
"""

from torch import nn


WINDOW_SIZE = 6
FEATURE_COUNT = 4
LSTM_HIDDEN = 48
LSTM_LATENT = 12


class DenseAE(nn.Module):
    def __init__(self, window: int = WINDOW_SIZE, features: int = FEATURE_COUNT) -> None:
        super().__init__()
        self.window = window
        self.features = features
        self.net = nn.Sequential(
            nn.Linear(window * (features + 1), 32),
            nn.ReLU(),
            nn.Linear(32, 8),
            nn.ReLU(),
            nn.Linear(8, 32),
            nn.ReLU(),
            nn.Linear(32, window * features),
        )

    def forward(self, x):
        return self.net(x.flatten(1)).reshape(-1, self.window, self.features)


class LSTMAE(nn.Module):
    def __init__(
        self,
        window: int = WINDOW_SIZE,
        features: int = FEATURE_COUNT,
        hidden: int = LSTM_HIDDEN,
        latent: int = LSTM_LATENT,
    ) -> None:
        super().__init__()
        self.window = window
        self.enc = nn.LSTM(features + 1, hidden, batch_first=True)
        self.lat = nn.Linear(hidden, latent)
        self.dec = nn.LSTM(latent, hidden, batch_first=True)
        self.out = nn.Linear(hidden, features)

    def forward(self, x):
        _, (h, _) = self.enc(x)
        z = self.lat(h[-1])
        y, _ = self.dec(z[:, None, :].expand(-1, self.window, -1))
        return self.out(y)
