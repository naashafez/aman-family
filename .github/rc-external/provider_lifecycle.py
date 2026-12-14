"""Read-only sandbox subscription checks. Never change a family entitlement."""
import re
from aman.payment_trial import checkout_status_request

def subscription_request(key,subscription_id):
    if not re.fullmatch(r'sk_test_[A-Za-z0-9_]{12,250}',key):raise ValueError('Test key required')
    if not re.fullmatch(r'sub_[A-Za-z0-9_]{5,250}',subscription_id):raise ValueError('Invalid subscription identifier')
    return 'https://api.stripe.com/v1/subscriptions/'+subscription_id,{'Authorization':'Bearer '+key}

def retrieve_subscription(client,request,expected_price):
    if not re.fullmatch(r'price_[A-Za-z0-9]{5,200}',expected_price):raise ValueError('Invalid expected test price')
    url,headers=request
    response=client.get(url,headers=headers);response.raise_for_status();v=response.json()
    if v.get('livemode') is not False or v.get('id')!=url.rsplit('/',1)[-1] or v.get('object')!='subscription':raise ValueError('Not the requested sandbox subscription')
    status=v.get('status');cancel=v.get('cancel_at_period_end')
    if status not in ('incomplete','incomplete_expired','trialing','active','past_due','canceled','unpaid','paused') or type(cancel) is not bool:raise ValueError('Unexpected subscription state')
    items=v.get('items',{})
    if items.get('has_more') is not False or not isinstance(items.get('data'),list) or len(items['data'])!=1:raise ValueError('Unexpected subscription items')
    item=items['data'][0];price=item.get('price',{})
    if price.get('id')!=expected_price or price.get('livemode') is not False or type(item.get('quantity')) is not int or item['quantity']!=1:raise ValueError('Unexpected price or quantity')
    return {'mode':'test_only','status':status,'cancel_at_period_end':cancel,'entitlement_changed':False}

def checkout_subscription(client,key,session_id,expected_price):
    url,headers=checkout_status_request(key,session_id)
    response=client.get(url,headers=headers);response.raise_for_status();v=response.json()
    if v.get('livemode') is not False or v.get('id')!=session_id or v.get('mode')!='subscription' or v.get('status')!='complete' or v.get('payment_status') not in ('paid','no_payment_required'):raise ValueError('Checkout not completed in sandbox')
    return retrieve_subscription(client,subscription_request(key,v.get('subscription') or ''),expected_price)
