"""Verify live cross-feature session, loan, audit, replay and reset data flows."""
import json
import os
import unittest
import urllib.request
import http.cookiejar
import uuid


class PortalJourneyTest(unittest.TestCase):
    """Exercise actual HTTP services with synthetic deterministic demo controls."""

    def setUp(self):
        """Create an authenticated operator session and restore the baseline."""
        self.base = os.environ.get('INTEGRATION_BASE_URL', 'http://localhost:8080')
        self.cookies = http.cookiejar.CookieJar()
        self.client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))
        self.call('GET', '/api/auth/csrf')
        self.call('POST', '/api/auth/login', {'userId': 'ana.analyst', 'password': 'demo'})
        self.call('GET', '/api/auth/csrf')
        self.call('POST', '/api/demo/reset')
        self.call('PUT', '/api/demo/clock', {'now': '2026-11-17T12:00:00-05:00'})

    def call(self, method, route, body=None):
        """Send one real session/CSRF request and return decoded status and JSON."""
        headers = {'Content-Type': 'application/json'}
        for cookie in self.cookies:
            if cookie.name == 'XSRF-TOKEN':
                headers['X-XSRF-TOKEN'] = cookie.value
        request = urllib.request.Request(self.base + route, data=None if body is None else json.dumps(body).encode(), headers=headers, method=method)
        try:
            response = self.client.open(request)
        except urllib.error.HTTPError as error:
            response = error
        return response.status, json.loads(response.read())

    def test_context_submission_audit_replay_reset(self):
        """Chain context, failed setup trigger, support replay, activity and reset."""
        status, context = self.call('GET', '/api/contracts/GR1000001/loan-context')
        self.assertEqual(status, 200)
        self.assertEqual(context['quote']['maximumAvailable'], 50000)
        self.call('PUT', '/api/demo/stub-mode', {'setup': 'SUCCESS', 'trigger': 'FAIL_THEN_SUCCEED', 'triggerLatencyMs': 0})
        request = {'clientRequestId': str(uuid.uuid4()), 'contractNumber': 'GR1000001', 'tradeDate': '2026-11-17', 'type': 0, 'loanAmount': 10000, 'loanAmountConfirm': 10000, 'interestRate': 7.5, 'payrollDeduction': False, 'autoTransfer': True, 'loanUse': 'FIVE_YEAR', 'confirmationHandling': '0', 'otherDeduction': {'apply': False}, 'checkStatus': 'PRINT', 'spousalApprovalReceived': True}
        status, original = self.call('POST', '/api/loans', request)
        self.assertEqual(status, 202)
        ref = original['loanRef']
        import time
        for _ in range(100):
            status, loan = self.call('GET', '/api/loans/' + ref)
            if loan['status'] != 'LOAN_CREATED':
                break
            time.sleep(.1)
        self.assertEqual(loan['status'], 'DISB_FAILED')
        self.assertEqual(self.call('POST', '/api/loans', request), (202, original))
        status, audit = self.call('GET', '/api/loans/' + ref + '/audit')
        self.assertEqual(status, 200)
        self.assertGreaterEqual(len(audit), 4)
        for event in audit:
            self.assertEqual(event['loanRef'], ref)
            self.assertEqual(event['correlationId'], original['correlationId'])
        self.assertEqual(self.call('POST', '/api/loans/' + ref + '/disbursement/replay')[0], 403)
        self.call('POST', '/api/auth/logout')
        self.call('GET', '/api/auth/csrf')
        self.call('POST', '/api/auth/login', {'userId': 'sam.support', 'password': 'demo'})
        self.call('GET', '/api/auth/csrf')
        self.assertEqual(self.call('POST', '/api/loans/' + ref + '/disbursement/replay')[0], 200)
        self.assertEqual(self.call('GET', '/api/loans/' + ref)[1]['status'], 'DISB_TRIGGERED')
        self.assertEqual(len(self.call('GET', '/api/demo/disbursements?loanId=' + loan['loanId'])[1]['items']), 1)
        self.assertEqual(self.call('POST', '/api/demo/reset')[0], 200)
        self.assertEqual(self.call('GET', '/api/loans/' + ref)[0], 404)
        self.assertEqual(self.call('GET', '/api/contracts/GR1000001')[1]['history'], [])


if __name__ == '__main__':
    unittest.main(verbosity=2)
