"""Signs in the member the VidStream gate names (docs/spikes/label-studio/sso.md)."""
import hmac
import os
import time

from django.contrib.auth.backends import RemoteUserBackend
from django.contrib.auth.middleware import RemoteUserMiddleware
from django.core.exceptions import ValidationError
from django.core.validators import validate_email


class GateUserMiddleware(RemoteUserMiddleware):
    header = 'HTTP_X_VIDSTREAM_USER'

    def process_request(self, request):
        # Trusted only with the gate's secret: anyone else's header is dropped. No secret, no trust.
        secret = os.environ.get('VIDSTREAM_GATE_SECRET', '')
        sent = request.META.get('HTTP_X_VIDSTREAM_GATE', '')
        if not (secret and hmac.compare_digest(sent.encode(), secret.encode())):
            request.META.pop(self.header, None)
        # uwsgi joins X_Vidstream_User, sent by the client, to the gate's header: "gate, client".
        elif not _is_email(request.META.get(self.header, '')):
            request.META.pop(self.header, None)
        super().process_request(request)
        # Label Studio's inactivity timeout logs out a session without it.
        if request.user.is_authenticated and 'last_login' not in request.session:
            request.session['last_login'] = time.time()


def _is_email(value):
    try:
        validate_email(value)
    except ValidationError:
        return False
    return True


class GateUserBackend(RemoteUserBackend):
    def clean_username(self, username):
        # Email is unique as stored: one account whatever the case.
        return username.strip().lower()

    def configure_user(self, request, user, created=True):
        if created:
            from organizations.models import Organization

            org = Organization.objects.first()
            user.username = user.email
            user.set_unusable_password()
            org.add_user(user)
            user.active_organization = org
            user.save()
        return user
